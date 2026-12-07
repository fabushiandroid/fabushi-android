package com.ombhrum.fabushi.telegram

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.ChatReaction
import com.ombhrum.fabushi.ConversationKind
import com.ombhrum.fabushi.FabushiFappHost
import com.ombhrum.fabushi.FabushiFappPermissionDiffGate
import com.ombhrum.fabushi.MiniAppPlatformBridge
import com.ombhrum.fabushi.buildDeferredMiniAppLaunchUrl
import com.ombhrum.fabushi.core.MahayanaHost
import com.ombhrum.fabushi.mika.MikaChannelCardEvent
import com.ombhrum.fabushi.mika.TelegramMikaChannel
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.util.Base64
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

const val DEFAULT_DESKTOP_SERVER_URL = "http://34.46.77.133:8080"

enum class TelegramSubScreen {
    HOME,
    CHAT,
    CONTACTS,
    CALLS_HISTORY,
    BOTFATHER,
    GLOBAL_DHARMA,
    TON_WALLET,
    HERMES_STUDIO,
    MAGPIE_GATEWAY,
    CLOUD_COMPUTER,
    MIKA_WORKSPACE,
    SETTINGS,
    MARKETPLACE,
    USAGE_CREDITS,
    ROUTINES_TASKS,
    COMMUNITY,
    BILLING_SUBSCRIPTIONS,
    CONTENT_HUB,
    ORCA_WORKSPACE,
}

enum class TelegramSettingsPage(val title: String, val subtitle: String) {
    OVERVIEW("设置", "账号、外观、安全与网络"),
    PROFILE_BIO("个人资料与简介", "头像、昵称、@用户名、个人签名"),
    CHAT_THEMES("聊天设置与主题外观", "日间/夜间主题、气泡圆角、字号、涂鸦壁纸"),
    PRIVACY_SECURITY("隐私与安全", "本地密码锁、生物识别、两步验证、端到端密钥"),
    NOTIFICATIONS_SOUNDS("通知与声音", "私聊、群组、频道提醒与震动反馈"),
    DATA_STORAGE("数据与存储", "缓存清理、自动下载媒体策略"),
    CHAT_FOLDERS("聊天分组文件夹", "自定义顶部滑动标签页与过滤规则"),
    DEVICES_SESSIONS("已登录设备与扫码配对", "桌面端 QR 登录与活跃会话管理"),
    POWER_SAVING("省电与动效管理", "低电量阈值、贴纸与壁纸动态效果"),
    LANGUAGE_TRANSLATE("语言与即时翻译", "多语言界面与聊天消息一键翻译"),
    STARS_WALLET("Telegram Stars 与 TON 钱包", "Stars 余额、礼物藏品与链上资产"),
    AI_PROVIDERS("AI 模型与供应商", "配置 OpenAI / Anthropic / Gemini / DeepSeek 等 API Key"),
    PROXY_SERVER("代理与服务器节点", "gpui_telegram_server 同步端点与 SOCKS5/MTProto"),
}

data class CallHistoryEntry(
    val id: String,
    val peerTitle: String,
    val conversationId: String,
    val isVideo: Boolean,
    val outgoing: Boolean,
    val missed: Boolean = false,
    val timeLabel: String,
    val durationLabel: String,
)

data class TelegramUiState(
    val subScreen: TelegramSubScreen = TelegramSubScreen.HOME,
    val settingsPage: TelegramSettingsPage = TelegramSettingsPage.OVERVIEW,
    val isAuthenticated: Boolean = false,
    val offlineLocalMode: Boolean = false,
    val isAuthenticating: Boolean = false,
    val authError: String? = null,
    val pendingTwoFactorChallengeToken: String? = null,
    val pendingTwoFactorHint: String? = null,
    val alipayAttemptId: String? = null,
    val alipayLoginUrl: String? = null,
    val alipayStatusText: String? = null,
    val emailCodeSentNotice: String? = null,
    val serverWsConnected: Boolean = false,
    val syncStatusLabel: String = "信息",
    val serverEndpoint: String = DEFAULT_DESKTOP_SERVER_URL,
    val proxyEnabled: Boolean = false,
    val proxyHost: String = "127.0.0.1:1080",
    val uiLanguage: String = "zh-CN",
    val showTranslateButton: Boolean = true,
    val autoTranslateChannels: Boolean = false,
    val powerSavingThreshold: Int = 20,
    val inAppSoundsEnabled: Boolean = true,
    val storageCacheMb: Double = 0.0,
    val twoFactorEnabled: Boolean = false,
    val themeSettings: TelegramThemeSettings = TelegramThemeSettings(),
    val passcodeConfigured: Boolean = false,
    val biometricUnlockEnabled: Boolean = true,
    val isLocked: Boolean = false,
    val passcodeVerifying: Boolean = false,
    val passcodeError: String? = null,
    val accounts: List<TelegramAccount> = emptyList(),
    val activeAccountId: String = "",
    val stories: List<TelegramStoryItem> = emptyList(),
    val viewingStoryId: String? = null,
    val folderTabs: List<TelegramFolderTab> = TelegramFolderFilter.DEFAULT_BUILT_IN_TABS,
    val selectedFolderId: String = "all",
    val archiveExpanded: Boolean = false,
    val globalSearchActive: Boolean = false,
    val globalSearchQuery: String = "",
    val globalSearchFilter: GlobalSearchFilter = GlobalSearchFilter.CHATS,
    val selectedChatIds: Set<String> = emptySet(),
    val chats: List<TelegramChatItem> = emptyList(),
    val activeChatId: String? = null,
    val activeTopicId: String? = null,
    val topicsByChat: Map<String, List<TelegramForumTopic>> = emptyMap(),
    val messagesByChat: Map<String, List<TelegramMessageItem>> = emptyMap(),
    val startedBotChatIds: Set<String> = emptySet(),
    val pinnedBannerIndexByChat: Map<String, Int> = emptyMap(),
    val inChatSearchActive: Boolean = false,
    val inChatSearchQuery: String = "",
    val replyTarget: TelegramMessageItem? = null,
    val editTarget: TelegramMessageItem? = null,
    val viewingMediaMessage: TelegramMessageItem? = null,
    val secretChatDialogChatId: String? = null,
    val channelStatsSnapshot: ChannelStatisticsSnapshot? = null,
    val discussionSheetMessage: TelegramMessageItem? = null,
    val discussionCommentsByMessage: Map<String, List<TelegramMessageItem>> = emptyMap(),
    val stickerPacks: List<StickerPackModel> = emptyList(),
    val gifCatalog: List<GifItemModel> = emptyList(),
    val slashCommands: List<SlashCommandSuggestion> = emptyList(),
    val recordingState: ActiveRecordingState = ActiveRecordingState(),
    val audioPlayback: FloatingAudioPlaybackState = FloatingAudioPlaybackState(),
    val callState: TelegramCallUiState = TelegramCallUiState(),
    val callHistory: List<CallHistoryEntry> = emptyList(),
    val talkOrbState: TalkModeOrbState = TalkModeOrbState(),
    val tonWallet: TonWalletUiState = TonWalletUiState(),
    val globalDharma: GlobalDharmaUiState = GlobalDharmaUiState(),
    val hermesStudio: HermesStudioUiState = HermesStudioUiState(),
    val magpieGateway: MagpieGatewayUiState = MagpieGatewayUiState(),
    val cloudComputer: CloudComputerUiState = CloudComputerUiState(),
    val codingAgentBots: List<CodingAgentBotItem> = emptyList(),
    val fabushiBots: List<FabushiBotItem> = emptyList(),
    val codingAgentProbes: List<CodingAgentProbeItem> = emptyList(),
    val serverSessions: List<ServerSessionItem> = emptyList(),
    val serverContacts: List<ServerContactItem> = emptyList(),
    val serverSearchResults: List<TelegramMessageItem> = emptyList(),
    val lastCreatedBotToken: String? = null,
    val botComputerBindings: Map<String, String> = emptyMap(),
    val lastBotProfileJson: String? = null,
    val userVault: UserVaultUiState = UserVaultUiState(),
    val miniAppPip: MiniAppPipSessionUi = MiniAppPipSessionUi(),
    val mikaSnapshot: MikaBridgeUiSnapshot = MikaBridgeUiSnapshot(),
    val composerAttachmentSheetOpen: Boolean = false,
    val toastBanner: String? = null,
    // Desktop v2.1.18 + OpenBot Mobile unified workspace & chat intelligence state
    val marketplace: MarketplaceUiState = MarketplaceUiState(),
    val usageCredits: UsageAndCreditsUiState = UsageAndCreditsUiState(),
    val routinesTasks: RoutinesAndTasksUiState = RoutinesAndTasksUiState(),
    val contextUsageByChat: Map<String, ContextUsageState> = emptyMap(),
    val planCardByChat: Map<String, ChatPlanCardModel> = emptyMap(),
    val queuedMessagesByChat: Map<String, List<QueuedMessageItem>> = emptyMap(),
    val backgroundTasks: List<BackgroundTaskItem> = emptyList(),
    val multiBotFloorByChat: Map<String, MultiBotFloorState> = emptyMap(),
    val inChatBrowser: InChatBrowserState = InChatBrowserState(),
    val whatsNewVisible: Boolean = false,
    val workspaceDrawerOpen: Boolean = false,
    val activeTraceModal: TurnTraceWaterfallModel? = null,
    val activeContextSheetChatId: String? = null,
    val splitPaneRailCollapsed: Boolean = false,
    // Desktop v2.2.6+ Flagship Alignment typed non-simulated contracts (M3 -> M4/M5)
    val inChatSearchState: InChatSearchState = InChatSearchState(),
    val pendingJumpToMessageId: String? = null,
    val chatPlansByChat: Map<Long, ChatPlanCardModel> = emptyMap(),
    val turnTracesByMessage: Map<String, TurnTraceWaterfallModel> = emptyMap(),
    val askUiBlocksByMessage: Map<String, AskUiBlockModel> = emptyMap(),
    val localCardsByChat: Map<Long, List<LocalAssistCardModel>> = emptyMap(),
    val mediaCacheById: Map<String, CachedMediaState> = emptyMap(),
    val e2eeStatus: E2eeCapabilityState = E2eeCapabilityState(),
    val availableModels: List<LiveModelOption> = emptyList(),
    val selectedReasoningEffort: ReasoningEffortLevel = ReasoningEffortLevel.MEDIUM,
    val customThemes: List<CustomJsonThemeSummary> = emptyList(),
    val scheduledMessagesByChat: Map<String, List<ScheduledMessageItem>> = emptyMap(),
    val activeInstantView: InstantViewArticle? = null,
    val billingState: BillingSubscriptionUiState = BillingSubscriptionUiState(),
    val communityState: CommunityUiState = CommunityUiState(),
    val contentHubState: ContentHubUiState = ContentHubUiState(),
    val orcaInboxState: OrcaInboxUiState = OrcaInboxUiState(),
    // M4 Flagship UI state hooks
    val isRefreshingChats: Boolean = false,
    val pausedQueueChats: Set<String> = emptySet(),
    // Desktop v2.7.1 Flagship Parity slices (Spec §8.4)
    val workflowsState: FabushiWorkflowsUiState = FabushiWorkflowsUiState(),
    val fappCatalogState: FabushiFappCatalogUiState = FabushiFappCatalogUiState(),
    val extensionSignInState: ExtensionSignInUiState = ExtensionSignInUiState(),
    val integrationsState: IntegrationsUiState = IntegrationsUiState(),
    val savedTags: List<SavedMessageTagItem> = emptyList(),
    val communityAlgoPrefs: CommunityAlgoPrefsUi = CommunityAlgoPrefsUi(),
    val communityTrending: List<CommunityTrendingItem> = emptyList(),
    val activeInlineBotResults: List<BotInlineResultItem> = emptyList(),
    val miniAppControlBanner: String? = null,
    val pollVotersByPollId: Map<String, List<PollVoterItem>> = emptyMap(),
    val joinRequestsByChat: Map<String, List<ChatJoinRequestItem>> = emptyMap(),
    val adminLogByChat: Map<String, List<ChatAdminLogEntry>> = emptyMap(),
    val chatBoostsByChat: Map<String, ChatBoostSummary> = emptyMap(),
    val sharedMediaByChatAndType: Map<String, List<TelegramMessageItem>> = emptyMap(),
    val activeCallbackAlert: Pair<String, String>? = null,
    val streamingHudByChat: Map<String, StreamingSessionHudState> = emptyMap(),
    val streamingRevealOverlayByMessage: Map<String, String> = emptyMap(),
    val agentWorkspaceByChat: Map<String, Map<String, String>> = emptyMap(),
    val activeSavedTagFilter: String? = null,
    // v2.8.0 Ultra-Fast Sync & Telegram iOS loading/status contracts (Spec §8.2)
    val loadingMessagesChatIds: Set<String> = emptySet(),
    val syncBannerText: String? = null,
) {
    val activeAccount: TelegramAccount?
        get() = accounts.firstOrNull { it.id == activeAccountId } ?: accounts.firstOrNull()

    val currentUser: TelegramAccount?
        get() = activeAccount

    val passcodeLocked: Boolean
        get() = isLocked

    val activeChat: TelegramChatItem?
        get() = activeChatId?.let { id -> chats.firstOrNull { it.id == id } }

    val remoteMcpGrants: List<RemoteMcpGrantItem>
        get() = cloudComputer.mcpGrants
}

class TelegramViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = getApplication<Application>()
    private val prefs = appContext.getSharedPreferences("fabushi.telegram.prefs", 0)
    private val generationFence = GenerationFence(1L)
    private val rustAccountGeneration = AtomicLong(1L)
    private val wsHttpClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
    private val wsLifecycleLock = Any()

    // Monotonic positive 63-bit integer nonce generator matching gpui_telegram_server (1..=i64::MAX)
    private val clientNonceSeq = AtomicLong((System.currentTimeMillis() * 1000L).coerceAtLeast(1L))

    fun nextClientNonce(): String {
        val seed = (System.currentTimeMillis() * 1000L).coerceAtLeast(1L)
        val next = clientNonceSeq.updateAndGet { prev ->
            val candidate = if (prev >= Long.MAX_VALUE - 1L) 1L else prev + 1L
            maxOf(candidate, seed).coerceAtLeast(1L)
        }
        return next.toString()
    }

    @Volatile private var serverWebSocket: WebSocket? = null
    @Volatile private var wsEndpoint: String? = null
    @Volatile private var wsToken: String? = null
    @Volatile private var wsShouldReconnect: Boolean = false
    @Volatile private var wsReconnectAttempt: Int = 0
    @Volatile private var wsReconnectJob: Job? = null
    @Volatile private var wsHeartbeatJob: Job? = null
    @Volatile private var wsFallbackPollJob: Job? = null
    @Volatile private var lastWsPongAtMs: Long = 0L
    @Volatile private var lastWsPingSentAtMs: Long = 0L
    @Volatile private var phase2DeferredJob: Job? = null
    @Volatile private var prefetchTopChatsJob: Job? = null
    @Volatile private var alipayAutoPollJob: Job? = null
    @Volatile private var marketplaceOAuthPollJob: Job? = null
    @Volatile private var currentServerUserId: Long? = null
    private val wsConnectCounter = AtomicInteger(0)
    private val mikaStepCounter = AtomicInteger(0)
    private val chatPtsMap = ConcurrentHashMap<Long, Long>()
    private val typingTimeoutJobs = ConcurrentHashMap<String, Job>()
    private val streamStartMsByChat = ConcurrentHashMap<String, Long>()
    private val pendingFappInstallByAppId = ConcurrentHashMap<String, Pair<FappCatalogEntry, String>>()
    private val deletedMessageTombstones = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
    private val chatsWithServerDraft = ConcurrentHashMap.newKeySet<String>()
    private val botMaterializationJobs = ConcurrentHashMap<String, Deferred<String?>>()
    private val materializedBotChatIds = ConcurrentHashMap<String, String>()
    private val chatTtlMutationEpoch = ConcurrentHashMap<String, Long>()
    private val messagePollMutationEpoch = ConcurrentHashMap<String, Long>()
    private val prefetchedChatIds = ConcurrentHashMap.newKeySet<String>()
    private val botIdleRefreshLastMs = ConcurrentHashMap<String, Long>()

    // 5-Rule Anti-Flicker In-Flight Mutation Guards (Tokenized CAS)
    private val inFlightMutationSeq = AtomicLong(0L)
    private val inFlightPinChats = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    private val inFlightMuteChats = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    private val inFlightArchiveChats = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    private val inFlightMessagePins = ConcurrentHashMap<String, Pair<Long, Set<String>>>()
    private val inFlightReactions = ConcurrentHashMap<String, Long>()

    // Per-domain monotonic mutation epochs (prevents stale refresh overwrites across all server domains)
    private val sessionsEpoch = AtomicLong(0L)
    private val contactsEpoch = AtomicLong(0L)
    private val foldersEpoch = AtomicLong(0L)
    private val computersEpoch = AtomicLong(0L)
    private val assistEpoch = AtomicLong(0L)
    private val remoteSessionsEpoch = AtomicLong(0L)
    private val mcpGrantsEpoch = AtomicLong(0L)
    private val botsEpoch = AtomicLong(0L)
    private val profileEpoch = AtomicLong(0L)
    private val chatsEpoch = AtomicLong(0L)
    private val marketplaceEpoch = AtomicLong(0L)
    private val usageEpoch = AtomicLong(0L)
    private val routinesEpoch = AtomicLong(0L)
    private val searchEpoch = AtomicLong(0L)
    private val passcodeVerifyInFlight = AtomicBoolean(false)
    private val chatMessagesEpoch = ConcurrentHashMap<String, AtomicLong>()
    private val chatPinsEpoch = ConcurrentHashMap<String, AtomicLong>()
    private val chatDraftEpoch = ConcurrentHashMap<String, AtomicLong>()

    private fun chatMessagesEpochFor(chatId: String): AtomicLong =
        chatMessagesEpoch.computeIfAbsent(chatId) { AtomicLong(0L) }

    private fun chatPinsEpochFor(chatId: String): AtomicLong =
        chatPinsEpoch.computeIfAbsent(chatId) { AtomicLong(0L) }

    private fun chatDraftEpochFor(chatId: String): AtomicLong =
        chatDraftEpoch.computeIfAbsent(chatId) { AtomicLong(0L) }

    internal fun currentGenerationForTest(): Long = generationFence.currentGeneration

    companion object {
        internal val RESERVED_FOLDER_TAB_IDS: Set<String> = setOf(
            "all", "personal", "unread", "pinned", "bots", "groups", "channels",
        )
        private val BUSY_BOT_STATES: Set<String> = setOf(
            "thinking",
            "writing",
            "running",
            "tool",
            "tool_running",
            "streaming",
            "routine_running",
            "searching",
            "browsing",
            "coding",
            "generating",
            "working",
            "executing",
            "planning",
            "compacting",
        )
        private const val DELETE_TOMBSTONE_TTL_MS = 30_000L
    }

    internal var wsBaseBackoffMs: Long = 1_000L
    internal val wsConnectCount: Int get() = wsConnectCounter.get()

    private val mahayanaHost: MahayanaHost? by lazy {
        runCatching { MahayanaHost(appContext) }.getOrNull()
    }

    private var mikaBridge: MikaBridgeCallbacks? = null
    private var mikaEventsJob: Job? = null
    private var actorId: String = "actor:local"
    private var callTimerJob: Job? = null
    @Volatile private var whatsNewAutoPromptEvaluated: Boolean = false
    private val mikaRunStepTimestamps = ConcurrentHashMap<String, MutableList<Pair<String, Long>>>()

    private val _state = MutableStateFlow(buildCleanInitialState())
    val state: StateFlow<TelegramUiState> = _state.asStateFlow()

    private val agentResilienceController: TelegramAgentResilienceController = TelegramAgentResilienceController(
        scope = viewModelScope,
        state = _state,
        rpc = ::hostRequestResult,
        httpClientProvider = { wsHttpClient },
        generationFence = generationFence,
        resolveContextUsage = ::resolveContextUsageForChat,
        appendMessage = ::appendMessageToChat,
        updateMessage = ::updateMessageInChat,
        sendMessage = { cid, txt -> sendComposerMessage(cid, txt) },
        onUnauthorized = ::handleUnauthorizedSession,
        onBanner = ::postBanner,
        nowTimeLabel = ::nowTimeLabel,
    )

    private val mediaVoiceController: TelegramMediaVoiceController = TelegramMediaVoiceController(
        appContext = appContext,
        scope = viewModelScope,
        state = _state,
        rpc = ::hostRequestResult,
        hostProvider = { mahayanaHost },
        generationFence = generationFence,
        isUnauthorizedError = ::isUnauthorizedError,
        onUnauthorized = ::handleUnauthorizedSession,
        onBanner = ::postBanner,
        currentUserIdProvider = { currentServerUserId },
        actorIdProvider = { actorId },
        bumpChatEpochs = { cid ->
            chatMessagesEpochFor(cid).incrementAndGet()
            chatsEpoch.incrementAndGet()
        },
        appendMessage = ::appendMessageToChat,
        updateMessage = ::updateMessageInChat,
        reconcileSent = { cid, localId, srvId, srvDateMs, blobId, thumb ->
            reconcileOutgoingMessageSent(cid, localId, srvId, srvDateMs, blobId, thumb)
        },
        nowTimeLabel = ::nowTimeLabel,
        nextClientNonce = ::nextClientNonce,
    )

    private val billingCommunityController: TelegramBillingCommunityController = TelegramBillingCommunityController(
        scope = viewModelScope,
        state = _state,
        rpc = ::hostRequestResult,
        generationFence = generationFence,
        onBanner = ::postBanner,
        onUnauthorized = ::handleUnauthorizedSession,
    )

    init {
        restorePersistedSettings()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            _state
                .map { cur ->
                    listOf(
                        cur.mikaSnapshot.pendingConfirmationPrompt,
                        cur.mikaSnapshot.pendingInputPrompt,
                        cur.mikaSnapshot.pendingAskId,
                        cur.mikaSnapshot.pendingAskThreadId,
                        cur.routinesTasks.approvals,
                        cur.hermesStudio.approvals,
                        cur.localCardsByChat,
                        cur.marketplace.connections,
                        cur.backgroundTasks,
                    )
                }
                .distinctUntilChanged()
                .collect { billingCommunityController.refreshOrcaInbox() }
        }
        refreshAllFromHost()
    }

    // ------------------------------------------------------------------------
    // Fail-Closed Host RPC Dispatch & Unauthorized Session Handler
    // ------------------------------------------------------------------------

    private fun hostRequestResult(method: String, params: JSONObject = JSONObject()): Result<JSONObject> {
        val host = mahayanaHost ?: return Result.failure(IllegalStateException("原生 Rust Host 未初始化"))
        return host.requestResult(method, params)
    }

    private fun isUnauthorizedError(err: Throwable?): Boolean {
        val msg = err?.message.orEmpty()
        return msg.contains("HTTP 401") ||
            (msg.contains("401") && (msg.contains("Unauthorized", ignoreCase = true) || msg.contains("invalid token", ignoreCase = true)))
    }

    private fun handleUnauthorizedSession(reason: String, expectedGen: Long? = null) {
        if (expectedGen != null) {
            if (!generationFence.compareAndAdvance(expectedGen)) return
        } else {
            generationFence.advance()
        }
        val prevAccountId = _state.value.activeAccountId
        searchEpoch.incrementAndGet()
        phase2DeferredJob?.cancel()
        phase2DeferredJob = null
        prefetchTopChatsJob?.cancel()
        prefetchTopChatsJob = null
        alipayAutoPollJob?.cancel()
        alipayAutoPollJob = null
        marketplaceOAuthPollJob?.cancel()
        marketplaceOAuthPollJob = null
        typingTimeoutJobs.values.forEach { it.cancel() }
        typingTimeoutJobs.clear()
        disconnectServerWebSocket()
        clearInFlightGuards()
        agentResilienceController.onAccountReset()
        mediaVoiceController.onAccountReset()
        billingCommunityController.onAccountReset()
        agentResilienceController.bumpEpochAsync()
        chatPtsMap.clear()
        mikaRunStepTimestamps.clear()
        currentServerUserId = null
        prefs.edit().putBoolean("offline_local_mode", false).apply()
        // Synchronous local SQLite session, local cards, and drafts clear (<1ms, zero network I/O)
        // before emitting signed-out UI state so immediate re-login cannot observe stale data.
        agentResilienceController.clearAccountLocalCardsAndDraftsSync(prevAccountId)
        hostRequestResult("telegram.server.logout")
        _state.update { prev ->
            buildCleanInitialState().copy(
                serverEndpoint = prev.serverEndpoint,
                themeSettings = prev.themeSettings,
                uiLanguage = prev.uiLanguage,
                showTranslateButton = prev.showTranslateButton,
                autoTranslateChannels = prev.autoTranslateChannels,
                powerSavingThreshold = prev.powerSavingThreshold,
                inAppSoundsEnabled = prev.inAppSoundsEnabled,
                passcodeConfigured = prev.passcodeConfigured,
                biometricUnlockEnabled = prev.biometricUnlockEnabled,
                storageCacheMb = prev.storageCacheMb,
                mikaSnapshot = prev.mikaSnapshot,
                isAuthenticated = false,
                offlineLocalMode = false,
                syncStatusLabel = "未登录",
                authError = reason.ifBlank { "登录会话已失效，请重新登录" },
                toastBanner = "会话已过期 (401)，请重新登录",
            )
        }
    }

    private fun clearInFlightGuards() {
        inFlightPinChats.clear()
        inFlightMuteChats.clear()
        inFlightArchiveChats.clear()
        inFlightMessagePins.clear()
        inFlightReactions.clear()
        deletedMessageTombstones.clear()
        chatsWithServerDraft.clear()
        botMaterializationJobs.values.forEach { it.cancel() }
        botMaterializationJobs.clear()
        materializedBotChatIds.clear()
        chatTtlMutationEpoch.clear()
        messagePollMutationEpoch.clear()
        prefetchedChatIds.clear()
        botIdleRefreshLastMs.clear()
    }

    fun attachMikaBridge(callbacks: MikaBridgeCallbacks?) {
        mikaBridge = callbacks
        mikaEventsJob?.cancel()
        mikaEventsJob = null
        if (callbacks != null) {
            val snap = callbacks.currentSnapshot()
            _state.update { cur ->
                val updatedNodes = cur.cloudComputer.nodes.map { node ->
                    if (node.id == "local-android-mika") node.copy(online = snap.available) else node
                }
                cur.copy(
                    mikaSnapshot = snap,
                    cloudComputer = cur.cloudComputer.copy(nodes = updatedNodes),
                )
            }
            val eventFlow = callbacks.channelEvents()
            if (eventFlow != null) {
                mikaEventsJob = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    eventFlow.collect { event ->
                        applyMikaChannelCardEvent(event)
                    }
                }
            }
        }
    }

    private fun normalizeMikaStepForDedup(raw: String): String {
        val trimmed = raw.trim()
        var s = trimmed
        val prefixes = listOf(
            "⚠️ 待确认：",
            "⚠️ 安全门控拦截待确认：",
            "❓ 等待补充输入：",
            "🤚 请求人工接管：",
            "📸 ",
            "🖼 已回传截图：",
            "⏸ ",
            "❌ ",
            "⏹ ",
            "✅ ",
            "待确认：",
        )
        for (p in prefixes) {
            if (s.startsWith(p)) {
                s = s.removePrefix(p).trim()
            }
        }
        if (trimmed.startsWith("✅")) {
            val colonIdx = s.indexOf('：')
            if (colonIdx in 1..40 && colonIdx < s.lastIndex) {
                s = s.substring(colonIdx + 1).trim()
            }
        }
        return s
    }

    private fun recordMikaStepTimestampIfDistinct(threadId: String, rawStep: String, tsMs: Long): Boolean {
        val clean = rawStep.trim()
        if (clean.isEmpty()) return false
        val norm = normalizeMikaStepForDedup(clean)
        val stepHistory = mikaRunStepTimestamps.computeIfAbsent(threadId) { mutableListOf() }
        synchronized(stepHistory) {
            val prevRaw = stepHistory.lastOrNull()?.first
            if (prevRaw != null) {
                val prevNorm = normalizeMikaStepForDedup(prevRaw)
                if (prevRaw == clean ||
                    (norm.isNotEmpty() && prevNorm.isNotEmpty() &&
                        (prevNorm == norm || norm.endsWith(prevNorm) || prevNorm.endsWith(norm)))
                ) {
                    return false
                }
            }
            stepHistory.add(clean to tsMs)
            return true
        }
    }

    private fun classifyMikaStepStatus(stepUpdate: String): String {
        val trimmed = stepUpdate.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            trimmed.startsWith("✅") ||
                trimmed.startsWith("任务完成") ||
                trimmed.startsWith("已完成") ||
                lower == "done" ||
                lower == "completed" ||
                lower.startsWith("task completed") ||
                lower.startsWith("completed:") ||
                lower.startsWith("done:") -> "completed"
            trimmed.startsWith("❌") ||
                trimmed.startsWith("⏹") ||
                trimmed.startsWith("任务未完成") ||
                trimmed.startsWith("任务已取消") ||
                trimmed.startsWith("任务已手动取消") ||
                trimmed.contains("失败") ||
                trimmed.contains("异常") ||
                trimmed.contains("已取消") ||
                trimmed.contains("已停止") ||
                lower.startsWith("failed") ||
                lower.startsWith("error") ||
                lower.startsWith("cancelled") ||
                lower.startsWith("canceled") ||
                lower.startsWith("stopped") ||
                lower.contains("task failed") ||
                lower.contains("task cancelled") ||
                lower.contains("task canceled") -> "failed"
            trimmed.startsWith("⚠️") ||
                trimmed.startsWith("❓") ||
                trimmed.startsWith("🤚") ||
                trimmed.startsWith("待确认") ||
                trimmed.startsWith("等待补充输入") ||
                trimmed.startsWith("请求人工接管") ||
                lower.startsWith("waiting confirmation") ||
                lower.startsWith("waiting takeover") ||
                lower.startsWith("waiting input") -> "waiting_confirmation"
            else -> "running"
        }
    }

    private fun clearMikaUnifiedTask(threadId: String? = null) {
        val cleanThread = threadId?.trim()?.takeIf { it.isNotEmpty() }
        _state.update { cur ->
            val nextTasks = if (cleanThread != null) {
                cur.backgroundTasks.filterNot {
                    it.id == "mika-$cleanThread" ||
                        (it.kind == BackgroundTaskKind.MIKA_PHONE && it.chatId == cleanThread)
                }
            } else {
                cur.backgroundTasks.filterNot {
                    it.kind == BackgroundTaskKind.MIKA_PHONE || it.id.startsWith("mika-")
                }
            }
            cur.copy(backgroundTasks = nextTasks)
        }
        if (cleanThread != null) {
            mikaRunStepTimestamps.remove(cleanThread)
        } else {
            mikaRunStepTimestamps.clear()
        }
        billingCommunityController.refreshOrcaInbox()
    }

    private fun applyMikaChannelCardEvent(event: MikaChannelCardEvent) {
        val chatId = event.threadId.ifBlank { _state.value.activeChatId ?: return }
        val cardId = "mika-evt-${event.deliveryId}"
        val nowMs = System.currentTimeMillis()
        val status = when (event.kind) {
            MikaChannelCardEvent.Kind.ASK_CONFIRM,
            MikaChannelCardEvent.Kind.ASK_INPUT,
            MikaChannelCardEvent.Kind.ASK_TAKEOVER -> "waiting_confirmation"
            MikaChannelCardEvent.Kind.RESULT -> "completed"
            else -> "running"
        }
        val validAskId = event.askId?.takeIf { AgentPayloadParsers.isValidAskUiIdentifier(it) }
        val rawAskBlock = when (event.kind) {
            MikaChannelCardEvent.Kind.ASK_CONFIRM -> AskUiBlockModel(
                id = validAskId ?: "mika-confirm-${event.deliveryId}",
                kind = AskUiBlockKind.CONFIRM,
                title = event.title?.ifBlank { null } ?: "Mika 操作确认",
                prompt = event.text,
                confirmHoldMs = 800,
                options = listOf(
                    AskUiOption("approve", "批准执行"),
                    AskUiOption("decline", "拒绝", isDestructive = true),
                ),
            )
            MikaChannelCardEvent.Kind.ASK_INPUT -> AskUiBlockModel(
                id = validAskId ?: "mika-input-${event.deliveryId}",
                kind = AskUiBlockKind.FORM,
                title = event.title?.ifBlank { null } ?: "Mika 需要补充信息",
                prompt = event.text,
                fields = listOf(AskUiFormField(id = "answer", name = "answer", label = "回复内容", required = true)),
            )
            MikaChannelCardEvent.Kind.ASK_TAKEOVER -> AskUiBlockModel(
                id = validAskId ?: "mika-takeover-${event.deliveryId}",
                kind = AskUiBlockKind.CHOICE,
                title = event.title?.ifBlank { null } ?: "Mika 请求人工接管",
                prompt = event.text,
                options = listOf(
                    AskUiOption("open_workspace", "打开 Mika 工作台"),
                    AskUiOption("stop_task", "停止任务", isDestructive = true),
                ),
            )
            else -> null
        }
        val askBlock = rawAskBlock?.let { AgentPayloadParsers.validateAskUiBlock(it).getOrNull() }

        recordMikaStepTimestampIfDistinct(chatId, event.text, nowMs)
        val realTrace = buildMikaRealTimestampTrace(cardId, chatId)

        val card = TelegramMessageItem(
            id = cardId,
            conversationId = chatId,
            senderId = "mika-local-agent",
            senderName = "Mika 手机操控智能体",
            text = event.text,
            contentType = if (event.kind == MikaChannelCardEvent.Kind.IMAGE) "photo" else "mikaTask",
            outgoing = false,
            time = nowTimeLabel(nowMs),
            timestampMs = nowMs,
            deliveryState = "sent",
            mikaTaskId = event.threadId,
            mikaTaskStatus = status,
            mikaStepLogs = listOf(event.text),
            mikaAskId = event.askId,
            mikaRequiresConfirmation = event.kind == MikaChannelCardEvent.Kind.ASK_CONFIRM,
            inlineKeyboard = if (event.inlineButtons.isNotEmpty()) listOf(InlineKeyboardRow(event.inlineButtons)) else emptyList(),
            mediaFileName = event.imageName,
            mediaSizeBytes = (event.imageSize ?: 0L).toInt().coerceAtLeast(0),
            askUiBlock = askBlock,
            turnTrace = realTrace,
        )
        appendMessageToChat(chatId, card, clearDraft = false)
        if (askBlock != null) {
            agentResilienceController.recordAskUiBlock(cardId, askBlock)
        }
        if (realTrace != null) {
            agentResilienceController.recordTurnTrace(cardId, realTrace)
        }
        syncMikaUnifiedOpenBotState(
            threadId = chatId,
            title = event.title?.ifBlank { null } ?: "Mika 手机操控任务",
            detail = event.text,
            status = status,
            isCompleted = event.kind == MikaChannelCardEvent.Kind.RESULT,
        )
        refreshMikaSnapshot()
    }

    private fun buildMikaRealTimestampTrace(messageId: String, threadId: String): TurnTraceWaterfallModel? {
        val entries = mikaRunStepTimestamps[threadId]?.let { list -> synchronized(list) { list.toList() } }.orEmpty()
        if (entries.isEmpty()) return null
        val t0 = entries.first().second
        val steps = mutableListOf<TurnStepItem>()
        val spans = mutableListOf<TraceSpanItem>()
        entries.forEachIndexed { idx, (label, ts) ->
            val nextTs = entries.getOrNull(idx + 1)?.second
            val realDeltaMs = nextTs?.let { (it - ts).coerceAtLeast(0L) }
            val failed = label.contains("失败") || label.contains("异常") || label.contains("error", ignoreCase = true)
            steps += TurnStepItem(
                id = "mika-step-$threadId-$idx",
                kind = if (idx == 0) TurnStepKind.THINKING else TurnStepKind.PROGRESS,
                label = label.take(80),
                detail = label,
                failed = failed,
                stderr = if (failed) label else null,
                durationMs = realDeltaMs,
            )
            if (realDeltaMs != null) {
                val startOffset = (ts - t0).coerceAtLeast(0L)
                spans += TraceSpanItem(
                    id = "mika-span-$threadId-$idx",
                    depth = if (idx == 0) 0 else 1,
                    kind = TraceSpanKind.TOOL,
                    label = label.take(44),
                    detail = label,
                    startMs = startOffset,
                    endMs = startOffset + realDeltaMs,
                    failed = failed,
                )
            }
        }
        return TurnTraceWaterfallModel(
            messageId = messageId,
            title = "Mika 执行追踪",
            agentName = "Mika",
            steps = steps,
            spans = spans,
            toolCalls = spans.size,
            errorCount = steps.count { it.failed },
            unavailable = false,
        )
    }

    private fun syncMikaUnifiedOpenBotState(
        threadId: String,
        title: String,
        detail: String,
        status: String,
        isCompleted: Boolean,
    ) {
        val bgTaskId = "mika-$threadId"
        val bgStatus = when (status) {
            "waiting_confirmation" -> BackgroundTaskStatus.WAITING
            "completed" -> BackgroundTaskStatus.COMPLETED
            "failed" -> BackgroundTaskStatus.FAILED
            else -> BackgroundTaskStatus.RUNNING
        }
        val recordedSteps = mikaRunStepTimestamps[threadId]?.let { list -> synchronized(list) { list.toList() } }.orEmpty()
        if (recordedSteps.size >= 3) {
            val planSteps = recordedSteps.mapIndexed { idx, (stepText, _) ->
                val stepStatus = when {
                    isCompleted || status == "completed" -> ChatPlanStepStatus.COMPLETED
                    idx < recordedSteps.lastIndex -> ChatPlanStepStatus.COMPLETED
                    else -> ChatPlanStepStatus.IN_PROGRESS
                }
                ChatPlanStepItem(
                    id = "mika-plan-step-$idx",
                    text = stepText.take(100),
                    status = stepStatus,
                )
            }
            agentResilienceController.upsertChatPlan(
                chatId = threadId,
                plan = ChatPlanCardModel(
                    planId = "mika-plan-$threadId",
                    chatId = threadId,
                    title = title,
                    steps = planSteps,
                    collapsed = isCompleted || status == "completed",
                    stopped = status == "failed",
                ),
            )
        }
        if (isCompleted || status == "completed" || status == "failed") {
            clearMikaUnifiedTask(threadId)
            return
        }
        _state.update { cur ->
            val item = BackgroundTaskItem(
                id = bgTaskId,
                chatId = threadId,
                title = title,
                kind = BackgroundTaskKind.MIKA_PHONE,
                status = bgStatus,
                detail = detail.take(120),
            )
            cur.copy(backgroundTasks = cur.backgroundTasks.filterNot { it.id == bgTaskId } + item)
        }
        billingCommunityController.refreshOrcaInbox()
    }

    fun refreshMikaSnapshot() {
        val callbacks = mikaBridge ?: return
        val snap = callbacks.currentSnapshot()
        _state.update { cur ->
            val updatedNodes = cur.cloudComputer.nodes.map { node ->
                if (node.id == "local-android-mika") node.copy(online = snap.available) else node
            }
            cur.copy(
                mikaSnapshot = snap,
                cloudComputer = cur.cloudComputer.copy(nodes = updatedNodes),
            )
        }
        billingCommunityController.refreshOrcaInbox()
    }

    fun clearToastBanner() {
        _state.update { it.copy(toastBanner = null) }
    }

    fun showToastBanner(message: String) {
        postBanner(message)
    }

    private fun postBanner(message: String) {
        _state.update { it.copy(toastBanner = message) }
    }

    private fun normalizeLanguageCode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "en", "en-us", "english" -> "en-US"
        "zh", "zh-cn", "简体中文", null, "" -> "zh-CN"
        else -> raw.trim()
    }

    private fun restorePersistedSettings() {
        // K-F24: Remove any legacy plaintext passcode stored in SharedPreferences immediately.
        if (prefs.contains("passcode_pin")) {
            prefs.edit().remove("passcode_pin").apply()
        }
        val passcodeEnabled = prefs.getBoolean("passcode_enabled", false)
        val presetWire = prefs.getString("theme_preset", TelegramThemePreset.APPLE_DAY.wire)
        val preset = TelegramThemePreset.entries.firstOrNull { it.wire == presetWire } ?: TelegramThemePreset.APPLE_DAY
        val wallpaperWire = prefs.getString("wallpaper_style", TelegramWallpaperStyle.SOLID_MINIMAL.wire)
        val wallpaper = TelegramWallpaperStyle.entries.firstOrNull { it.wire == wallpaperWire } ?: TelegramWallpaperStyle.SOLID_MINIMAL
        val savedEndpoint = prefs.getString("server_endpoint", DEFAULT_DESKTOP_SERVER_URL)
            ?.takeIf {
                it.isNotBlank() &&
                    it != "https://telegram-sync.ombhrum.com" &&
                    it != "https://telegram.fabushi.ombhrum.com"
            }
            ?: DEFAULT_DESKTOP_SERVER_URL
        val savedOffline = prefs.getBoolean("offline_local_mode", false)
        val savedLanguage = normalizeLanguageCode(prefs.getString("ui_language", "zh-CN"))
        val savedShowTranslate = prefs.getBoolean("show_translate_button", true)
        val savedAutoTranslate = prefs.getBoolean("auto_translate_channels", false)
        val savedPowerThreshold = prefs.getInt("power_saving_threshold", 20).coerceIn(5, 80)
        val savedInAppSounds = prefs.getBoolean("in_app_sounds_enabled", true)
        val savedBackdropScene = OpenBotBackdropScene.fromWire(prefs.getString("backdrop_scene", OpenBotBackdropScene.NONE.wire))
        val savedBackdropStrength = prefs.getFloat("backdrop_strength", 0.55f).coerceIn(0f, 1f)
        val savedColorMode = MessageColorMode.fromWire(prefs.getString("message_color_mode", MessageColorMode.NONE.wire))
        val savedCustomMsgColor = prefs.getLong("custom_message_color", 0xFF126FD4L)
        val savedChatDetails = ChatDetailPreferences(
            showThinkingSteps = prefs.getBoolean("chat_show_thinking", true),
            showMemoryChanges = prefs.getBoolean("chat_show_memory", true),
            collapseCompletedPlans = prefs.getBoolean("chat_collapse_plans", false),
            seeThroughBubbles = prefs.getBoolean("chat_see_through_bubbles", false),
            hapticsEnabled = prefs.getBoolean("chat_haptics_enabled", true),
            reducedMotion = prefs.getBoolean("chat_reduced_motion", false),
        )
        val savedSplitRailCollapsed = prefs.getBoolean("split_pane_rail_collapsed", false)
        val savedCustomThemeId = prefs.getString("active_custom_theme_id", null)?.takeIf { it.isNotBlank() }
        val savedCustomThemeAppearance = prefs.getString("custom_theme_appearance", null)?.takeIf { it.isNotBlank() }
        val savedCustomThemePalette = prefs.getString("custom_theme_palette_json", null)?.let { raw ->
            runCatching {
                val obj = JSONObject(raw)
                buildMap<String, String> {
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        obj.optNullableString(k)?.let { put(k, it) }
                    }
                }
            }.getOrDefault(emptyMap())
        }.orEmpty()

        _state.update { current ->
            current.copy(
                serverEndpoint = savedEndpoint,
                offlineLocalMode = savedOffline,
                uiLanguage = savedLanguage,
                showTranslateButton = savedShowTranslate,
                autoTranslateChannels = savedAutoTranslate,
                powerSavingThreshold = savedPowerThreshold,
                inAppSoundsEnabled = savedInAppSounds,
                passcodeConfigured = passcodeEnabled,
                isLocked = passcodeEnabled,
                splitPaneRailCollapsed = savedSplitRailCollapsed,
                themeSettings = current.themeSettings.copy(
                    preset = preset,
                    customAccentArgb = prefs.getLong("custom_accent", 0xFF007AFFL),
                    customDark = prefs.getBoolean("custom_dark", false),
                    bubbleCornerRadiusDp = prefs.getInt("bubble_radius", 18).coerceIn(4, 18),
                    messageFontSizeSp = prefs.getInt("font_size", 15).coerceIn(12, 22),
                    wallpaperStyle = wallpaper,
                    wallpaperDimPercent = prefs.getInt("wallpaper_dim", 0).coerceIn(0, 80),
                    backdropScene = savedBackdropScene,
                    backdropStrength = savedBackdropStrength,
                    messageColorMode = savedColorMode,
                    customMessageColorArgb = savedCustomMsgColor,
                    chatDetails = savedChatDetails,
                    activeCustomThemeId = savedCustomThemeId,
                    customThemePalette = savedCustomThemePalette,
                    customThemeAppearance = savedCustomThemeAppearance,
                ),
            )
        }
        refreshLocalMediaCacheMbAsync()
    }

    fun measureLocalMediaCacheMb(): Double = mediaVoiceController.measureLocalMediaCacheMb()

    private fun refreshLocalMediaCacheMbAsync() {
        viewModelScope.launch(Dispatchers.IO) {
            val mb = measureLocalMediaCacheMb()
            _state.update { it.copy(storageCacheMb = mb) }
        }
    }

    fun refreshAllFromHost() {
        val capturedGen = generationFence.currentGeneration
        _state.update {
            it.copy(
                syncStatusLabel = "同步中…",
                syncBannerText = if (isEnglishLanguage(it.uiLanguage)) "Updating…" else "同步中…",
                isRefreshingChats = true,
            )
        }
        viewModelScope.launch {
            var completedUpdate = false
            try {
                withContext(Dispatchers.IO) {
                    val prefEndpoint = prefs.getString("server_endpoint", null)
                        ?.takeIf {
                            it.isNotBlank() &&
                                it != "https://telegram-sync.ombhrum.com" &&
                                it != "https://telegram.fabushi.ombhrum.com"
                        }
                    if (prefEndpoint != null) {
                        hostRequestResult(
                            "telegram.server.configureEndpoint",
                            JSONObject().put("endpoint", prefEndpoint),
                        )
                    }

                    // Phase 0 (<15ms, local SQLite only): hydrate cached bootstrap + connect WS immediately
                    val cachedBootstrap = hostRequestResult(
                        "telegram.server.getCachedBootstrap",
                        JSONObject().put("maxChats", 200),
                    ).getOrNull()
                    val serverSession = hostRequestResult("telegram.server.session").getOrNull()
                    val hasServerToken = serverSession?.optBoolean("authenticated", false) == true
                    val sessionToken = serverSession?.optNonNullString("token").orEmpty()
                    val sessionEndpoint = prefEndpoint
                        ?: serverSession?.optNonNullString("endpoint")?.ifBlank { null }
                        ?: cachedBootstrap?.optNonNullString("endpoint")?.ifBlank { null }
                        ?: _state.value.serverEndpoint

                    if (!generationFence.isCurrent(capturedGen)) return@withContext

                    if (cachedBootstrap != null && cachedBootstrap.optBoolean("hasAuthToken", false) && hasServerToken) {
                        val cachedChats = parseServerChats(cachedBootstrap)
                        val cachedFolders = parseServerFolders(cachedBootstrap)
                        val cachedMyBotsObj = cachedBootstrap.optJSONArray("myBots")?.let { JSONObject().put("bots", it) }
                        val cachedFabushiBotsObj = cachedBootstrap.optJSONArray("fabushiBots")?.let { JSONObject().put("bots", it) }
                        val cachedBots = if (cachedMyBotsObj != null || cachedFabushiBotsObj != null) {
                            mergeServerBots(cachedMyBotsObj, cachedFabushiBotsObj)
                        } else emptyList()
                        val cachedSess = cachedBootstrap.optJSONObject("session")
                        val cachedUid = cachedSess?.optLong("user_id")?.takeIf { it > 0L }
                            ?: serverSession.optLong("userId").takeIf { it > 0L }
                        val cachedUsername = cachedSess?.optNullableString("username")
                            ?: serverSession.optNullableString("username")
                        val cachedFirstName = cachedSess?.optNullableString("first_name")
                            ?: serverSession.optNullableString("firstName")
                        if (cachedUid != null && currentServerUserId == null) {
                            currentServerUserId = cachedUid
                        }
                        if (cachedChats.isNotEmpty() || cachedFolders.isNotEmpty() || cachedBots.isNotEmpty() || cachedUid != null) {
                            _state.update { prev ->
                                if (!generationFence.isCurrent(capturedGen)) return@update prev
                                val mergedChats = if (cachedChats.isNotEmpty()) {
                                    sortTelegramChats(syncFabushiBotsToChats(mergeServerChats(prev.chats, cachedChats), cachedBots.ifEmpty { prev.fabushiBots }))
                                } else prev.chats
                                val displayName = cachedFirstName?.ifBlank { null } ?: cachedUsername?.ifBlank { null }
                                val bootstrappedAccounts = if (prev.accounts.isEmpty() && !displayName.isNullOrBlank()) {
                                    listOf(
                                        TelegramAccount(
                                            id = cachedUid?.let { "user:$it" } ?: "user:${cachedUsername ?: "me"}",
                                            slotIndex = 0,
                                            displayName = displayName,
                                            username = cachedUsername?.let { if (it.startsWith("@")) it else "@$it" } ?: "",
                                            phone = "",
                                            bio = "",
                                            isActive = true,
                                            isPremium = false,
                                            statusText = "",
                                        ),
                                    )
                                } else prev.accounts
                                prev.copy(
                                    isAuthenticated = true,
                                    serverEndpoint = sessionEndpoint,
                                    chats = mergedChats,
                                    folderTabs = if (cachedFolders.isNotEmpty()) {
                                        TelegramFolderFilter.DEFAULT_BUILT_IN_TABS + cachedFolders
                                    } else prev.folderTabs,
                                    fabushiBots = if (cachedBots.isNotEmpty()) cachedBots else prev.fabushiBots,
                                    codingAgentBots = if (cachedBots.isNotEmpty()) cachedBots.mapNotNull { it.codingAgent } else prev.codingAgentBots,
                                    accounts = bootstrappedAccounts,
                                    activeAccountId = prev.activeAccountId.ifBlank { bootstrappedAccounts.firstOrNull()?.id.orEmpty() },
                                )
                            }
                        }
                    }

                    // Connect WS ONCE immediately in Phase 0 if we have a token (never twice in same refresh!)
                    val wsConnectedForThisRefresh = if (serverSession != null && hasServerToken && sessionToken.isNotBlank()) {
                        connectServerWebSocket(sessionEndpoint, sessionToken, capturedGen)
                        true
                    } else {
                        disconnectServerWebSocket()
                        false
                    }

                    // Phase 1: Critical Path — Parallel network fetch (`me`, `listChats`, `listFolders`, `listMyBots`, `listFabushiBots`)
                    var liveAuthenticated = false
                    var liveUserId: Long? = null
                    var liveUsername: String? = null
                    var liveFirstName: String? = null
                    var liveBio = ""
                    var livePhone = ""
                    var unauthorizedReason: String? = null
                    var serverChatsParsed: List<TelegramChatItem>? = null
                    var serverFoldersParsed: List<TelegramFolderTab>? = null
                    var serverBotsParsed: List<FabushiBotItem>? = null

                    val capturedProfileEpoch = profileEpoch.get()
                    val capturedChatsEpoch = chatsEpoch.get()
                    val capturedFoldersEpoch = foldersEpoch.get()
                    val capturedBotsEpoch = botsEpoch.get()

                    if (serverSession != null && hasServerToken && sessionToken.isNotBlank()) {
                        coroutineScope {
                            val meDef = async { hostRequestResult("telegram.server.me") }
                            val chatsDef = async { hostRequestResult("telegram.server.listChats") }
                            val foldersDef = async { hostRequestResult("telegram.server.listFolders") }
                            val myBotsDef = async { hostRequestResult("telegram.server.listMyBots") }
                            val fabushiBotsDef = async { hostRequestResult("telegram.server.listFabushiBots") }

                            val meResult = meDef.await()
                            val meResp = meResult.getOrNull()
                            val meErr = meResult.exceptionOrNull()
                            if (meResp != null) {
                                liveAuthenticated = true
                                liveUserId = meResp.optLong("user_id").takeIf { it > 0L }
                                    ?: meResp.optLong("id").takeIf { it > 0L }
                                    ?: serverSession.optLong("userId").takeIf { it > 0L }
                                liveUsername = meResp.optNullableString("username")
                                    ?: serverSession.optNullableString("username")
                                liveFirstName = meResp.optNullableString("first_name")
                                    ?: serverSession.optNullableString("firstName")
                                liveBio = meResp.optNonNullString("bio", "")
                                livePhone = meResp.optNonNullString("phone", "")
                            } else if (isUnauthorizedError(meErr)) {
                                unauthorizedReason = meErr?.message ?: "HTTP 401: Unauthorized"
                                liveAuthenticated = false
                            } else {
                                // Offline or transient network error: keep stored identity without fabricating chats
                                liveAuthenticated = true
                                liveUserId = serverSession.optLong("userId").takeIf { it > 0L }
                                liveUsername = serverSession.optNullableString("username")
                                liveFirstName = serverSession.optNullableString("firstName")
                            }

                            val chatsResult = chatsDef.await()
                            if (unauthorizedReason == null && isUnauthorizedError(chatsResult.exceptionOrNull())) {
                                unauthorizedReason = chatsResult.exceptionOrNull()?.message ?: "HTTP 401"
                                liveAuthenticated = false
                            } else if (liveAuthenticated) {
                                chatsResult.getOrNull()?.let { serverChatsParsed = parseServerChats(it) }
                            }

                            if (unauthorizedReason == null && liveAuthenticated) {
                                // Emit chats immediately as soon as `me` + `listChats` return!
                                val initialChats = serverChatsParsed
                                if (initialChats != null && generationFence.isCurrent(capturedGen)) {
                                    currentServerUserId = liveUserId
                                    _state.update { prev ->
                                        val merged = mergeServerChats(prev.chats, initialChats, capturedChatsEpoch)
                                        prev.copy(
                                            isAuthenticated = true,
                                            serverEndpoint = sessionEndpoint,
                                            chats = sortTelegramChats(syncFabushiBotsToChats(merged, prev.fabushiBots)),
                                            syncBannerText = null,
                                            isRefreshingChats = false,
                                        )
                                    }
                                }
                                foldersDef.await().getOrNull()?.let { serverFoldersParsed = parseServerFolders(it) }
                                val myBotsResp = myBotsDef.await().getOrNull()
                                val fabushiBotsResp = fabushiBotsDef.await().getOrNull()
                                if (myBotsResp != null || fabushiBotsResp != null) {
                                    serverBotsParsed = mergeServerBots(myBotsResp, fabushiBotsResp)
                                }
                            } else {
                                foldersDef.cancel()
                                myBotsDef.cancel()
                                fabushiBotsDef.cancel()
                            }
                        }
                    }

                    if (!generationFence.isCurrent(capturedGen)) return@withContext

                    if (unauthorizedReason != null) {
                        handleUnauthorizedSession(unauthorizedReason, capturedGen)
                        completedUpdate = true
                        return@withContext
                    }

                    currentServerUserId = liveUserId
                    if (!liveAuthenticated && wsConnectedForThisRefresh) {
                        disconnectServerWebSocket()
                    }

                    // Emit Phase-1 settled chats, folders, and bots immediately (UI skeleton cleared in 1 RTT!)
                    _state.update { prev ->
                        val displayName = liveFirstName?.ifBlank { null } ?: liveUsername?.ifBlank { null }
                        val resolvedAccount = if (liveAuthenticated && !displayName.isNullOrBlank()) {
                            TelegramAccount(
                                id = liveUserId?.let { "user:$it" } ?: "user:${liveUsername ?: "me"}",
                                slotIndex = 0,
                                displayName = displayName,
                                username = liveUsername?.let { if (it.startsWith("@")) it else "@$it" } ?: "",
                                phone = livePhone,
                                bio = liveBio,
                                isActive = true,
                                isPremium = false,
                                statusText = "",
                            )
                        } else null

                        val preserveSwitchedActive = prev.activeAccountId.isNotBlank() &&
                            resolvedAccount != null &&
                            prev.activeAccountId != resolvedAccount.id &&
                            prev.accounts.any { it.id == prev.activeAccountId && it.isActive }
                        val applyProfile = !preserveSwitchedActive && (
                            profileEpoch.get() == capturedProfileEpoch ||
                                prev.accounts.isEmpty() ||
                                prev.isAuthenticated != liveAuthenticated
                            )
                        val mergedAccounts = if (resolvedAccount != null) {
                            val extras = prev.accounts.filterNot {
                                it.id == resolvedAccount.id ||
                                    (resolvedAccount.username.isNotBlank() && it.username.equals(resolvedAccount.username, ignoreCase = true))
                            }
                            listOf(resolvedAccount.copy(slotIndex = 0, isActive = true)) +
                                extras.mapIndexed { idx, acc -> acc.copy(slotIndex = idx + 1, isActive = false) }
                        } else prev.accounts

                        var next = prev.copy(
                            isAuthenticated = liveAuthenticated,
                            serverEndpoint = sessionEndpoint,
                            syncStatusLabel = if (liveAuthenticated) prev.syncStatusLabel else "信息（离线）",
                            syncBannerText = null,
                            isRefreshingChats = false,
                            accounts = if (applyProfile && resolvedAccount != null) mergedAccounts else prev.accounts,
                            activeAccountId = if (applyProfile && resolvedAccount != null) resolvedAccount.id else prev.activeAccountId,
                        )

                        val chatsParsed = serverChatsParsed
                        if (chatsParsed != null) {
                            // R7 (RC-4): NEVER discard fetched chats on chatsEpoch mismatch; merge cleanly instead.
                            val merged = mergeServerChats(next.chats, chatsParsed, capturedChatsEpoch)
                            next = next.copy(chats = sortTelegramChats(merged))
                        } else if (!liveAuthenticated && !prev.offlineLocalMode) {
                            next = next.copy(chats = emptyList(), messagesByChat = emptyMap())
                        }

                        val foldersParsed = serverFoldersParsed
                        if (foldersParsed != null && foldersEpoch.get() == capturedFoldersEpoch) {
                            next = next.copy(
                                folderTabs = TelegramFolderFilter.DEFAULT_BUILT_IN_TABS + foldersParsed,
                            )
                        }
                        val botsParsed = serverBotsParsed
                        if (botsParsed != null && botsEpoch.get() == capturedBotsEpoch) {
                            val codingFromBots = botsParsed.mapNotNull { it.codingAgent }
                            next = next.copy(
                                fabushiBots = botsParsed,
                                codingAgentBots = codingFromBots,
                                chats = syncFabushiBotsToChats(next.chats, botsParsed),
                            )
                        } else if (next.fabushiBots.isNotEmpty() && next.chats.isNotEmpty()) {
                            next = next.copy(
                                chats = syncFabushiBotsToChats(next.chats, next.fabushiBots),
                            )
                        }
                        next = next.copy(availableModels = computeAvailableModels(next))
                        next
                    }
                    completedUpdate = true

                    // Phase 2: Parallel deferred background refresh for secondary server & local domains
                    val runPhase2: suspend () -> Unit = {
                        try {
                            hydratePhase2BackgroundDomains(
                                capturedGen = capturedGen,
                                liveAuthenticated = liveAuthenticated,
                                liveUserId = liveUserId,
                                liveUsername = liveUsername,
                                liveFirstName = liveFirstName,
                                liveBio = liveBio,
                                livePhone = livePhone,
                                capturedProfileEpoch = capturedProfileEpoch,
                            )
                        } finally {
                            if (generationFence.isCurrent(capturedGen)) {
                                _state.update { prev ->
                                    if (prev.syncStatusLabel == "同步中…") {
                                        prev.copy(
                                            syncStatusLabel = if (prev.isAuthenticated) "信息" else "信息（离线）",
                                            syncBannerText = null,
                                            isRefreshingChats = false,
                                        )
                                    } else prev
                                }
                            }
                        }
                    }
                    if (liveAuthenticated) {
                        phase2DeferredJob?.cancel()
                        phase2DeferredJob = viewModelScope.launch(Dispatchers.IO) {
                            runPhase2()
                        }
                        scheduleTopChatsPrefetch(capturedGen)
                    } else {
                        runPhase2()
                    }
                }
            } finally {
                if (generationFence.isCurrent(capturedGen) && !completedUpdate) {
                    _state.update { prev ->
                        val nextLabel = if (prev.syncStatusLabel == "同步中…") {
                            if (prev.isAuthenticated) "信息" else "信息（离线）"
                        } else prev.syncStatusLabel
                        prev.copy(syncStatusLabel = nextLabel, syncBannerText = null, isRefreshingChats = false)
                    }
                }
            }
        }
    }

    private suspend fun hydratePhase2BackgroundDomains(
        capturedGen: Long,
        liveAuthenticated: Boolean,
        liveUserId: Long?,
        liveUsername: String?,
        liveFirstName: String?,
        liveBio: String,
        livePhone: String,
        capturedProfileEpoch: Long,
    ) {
        if (!generationFence.isCurrent(capturedGen)) return
        val capturedContactsEpoch = contactsEpoch.get()
        val capturedSessionsEpoch = sessionsEpoch.get()
        val capturedComputersEpoch = computersEpoch.get()
        val capturedAssistEpoch = assistEpoch.get()
        val capturedRemoteSessionsEpoch = remoteSessionsEpoch.get()
        val capturedMcpGrantsEpoch = mcpGrantsEpoch.get()

        var serverContactsParsed: List<ServerContactItem>? = null
        var serverSessionsParsed: List<ServerSessionItem>? = null
        var serverComputersParsed: List<ComputerNodeItem>? = null
        var serverAssistResp: JSONObject? = null
        var serverRemoteSessionsParsed: List<RemoteSessionItem>? = null
        var serverMcpGrantsResp: JSONObject? = null
        var accountsResp: JSONObject? = null
        var walletResp: JSONObject? = null
        var walletCollectiblesResp: JSONObject? = null
        var dharmaStatusResp: JSONObject? = null
        var dharmaBootstrapResp: JSONObject? = null
        var dharmaCountriesResp: JSONObject? = null
        var magpieProvidersResp: JSONObject? = null
        var hermesSessionsResp: JSONObject? = null
        var hermesMemoryResp: JSONObject? = null
        var hermesSkillsResp: JSONObject? = null
        var hermesCronResp: JSONObject? = null
        var hermesKanbanResp: JSONObject? = null
        var hermesApprovalsResp: JSONObject? = null
        var streamResp: JSONObject? = null
        var actionBusCatsResp: JSONObject? = null
        var localNodesResp: JSONObject? = null
        var mikaResp: JSONObject? = null
        var vaultEnvResp: JSONObject? = null
        var cacheMb = _state.value.storageCacheMb

        coroutineScope {
            val contactsDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.listContacts").getOrNull() } else null
            val sessionsDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.listSessions").getOrNull() } else null
            val computersDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.listComputers").getOrNull() } else null
            val assistDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.assistInfo").getOrNull() } else null
            val remoteSessionsDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.listRemoteSessions").getOrNull() } else null
            val mcpGrantsDef = if (liveAuthenticated) async { hostRequestResult("telegram.server.listMcpGrants").getOrNull() } else null
            val cacheMbDef = async { measureLocalMediaCacheMb() }
            val localDef = async {
                val access = hostRequestResult(
                    "feature.messaging.access.issue",
                    JSONObject()
                        .put("deviceId", "android:native")
                        .put("sessionId", "account-session:android-native")
                        .put("scopes", JSONArray(listOf("messaging", "calls", "blobsRead", "blobsWrite", "payments", "miniApps"))),
                ).getOrNull()
                access?.optNonNullString("actorId")?.takeIf { it.isNotBlank() }?.let { actorId = it }

                accountsResp = hostRequestResult("telegram.auth.accountsList").getOrNull()
                accountsResp?.optLong("generation")?.takeIf { it > 0L }?.let { rustAccountGeneration.set(it) }
                walletResp = hostRequestResult("wallet.status").getOrNull()
                walletCollectiblesResp = hostRequestResult("wallet.collectibles").getOrNull()
                dharmaStatusResp = hostRequestResult("fabushiMiniapp.status").getOrNull()
                dharmaBootstrapResp = hostRequestResult("fabushiMiniapp.bootstrap").getOrNull()
                dharmaCountriesResp = hostRequestResult("fabushiMiniapp.countries").getOrNull()
                magpieProvidersResp = hostRequestResult("magpie.providers").getOrNull()
                hermesSessionsResp = hostRequestResult("hermes.sessions").getOrNull()
                hermesMemoryResp = hostRequestResult("hermes.memoryGet").getOrNull()
                hermesSkillsResp = hostRequestResult("hermes.skillsList").getOrNull()
                hermesCronResp = hostRequestResult("hermes.cronList").getOrNull()
                hermesKanbanResp = hostRequestResult("hermes.kanbanBoard").getOrNull()
                hermesApprovalsResp = hostRequestResult("hermes.approvalsList").getOrNull()
                streamResp = hostRequestResult("remote.getStreamSettings").getOrNull()
                actionBusCatsResp = hostRequestResult("remote.actionBusCategories").getOrNull()
                localNodesResp = hostRequestResult("computer.listNodes").getOrNull()
                mikaResp = hostRequestResult("mika.bridgeStatus").getOrNull()
                val vaultUid = liveUserId?.let { "user:$it" } ?: _state.value.activeAccountId.ifBlank { "local" }
                vaultEnvResp = hostRequestResult(
                    "userVault.getEnvelope",
                    JSONObject().put("userId", vaultUid),
                ).getOrNull()
            }

            contactsDef?.await()?.let { serverContactsParsed = parseServerContacts(it) }
            sessionsDef?.await()?.let { serverSessionsParsed = parseServerSessions(it) }
            computersDef?.await()?.let { serverComputersParsed = parseServerComputers(it) }
            serverAssistResp = assistDef?.await()
            remoteSessionsDef?.await()?.let { serverRemoteSessionsParsed = parseRemoteSessions(it) }
            serverMcpGrantsResp = mcpGrantsDef?.await()
            cacheMb = cacheMbDef.await()
            localDef.await()
        }

        if (!generationFence.isCurrent(capturedGen)) return

        _state.update { prev ->
            if (!generationFence.isCurrent(capturedGen)) return@update prev
            val displayName = liveFirstName?.ifBlank { null } ?: liveUsername?.ifBlank { null }
            val resolvedAccount = if (liveAuthenticated && !displayName.isNullOrBlank()) {
                TelegramAccount(
                    id = liveUserId?.let { "user:$it" } ?: "user:${liveUsername ?: "me"}",
                    slotIndex = 0,
                    displayName = displayName,
                    username = liveUsername?.let { if (it.startsWith("@")) it else "@$it" } ?: "",
                    phone = livePhone,
                    bio = liveBio,
                    isActive = true,
                    isPremium = false,
                    statusText = "",
                )
            } else null

            val persistedAccounts = accountsResp?.optJSONArray("accounts")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONObject(i) ?: continue
                        val aid = a.optNonNullString("accountId").ifBlank { continue }
                        val uname = a.optNonNullString("username").trim().let {
                            if (it.isBlank()) "" else if (it.startsWith("@")) it else "@$it"
                        }
                        add(
                            TelegramAccount(
                                id = aid,
                                slotIndex = i,
                                displayName = a.optNonNullString("displayName").ifBlank { uname.trimStart('@').ifBlank { aid } },
                                username = uname,
                                phone = a.optNonNullString("phone", ""),
                                bio = "",
                                isActive = a.optBoolean("active", false),
                                isPremium = false,
                                statusText = "",
                            ),
                        )
                    }
                }
            }.orEmpty()

            val activePersistedId = persistedAccounts.firstOrNull { it.isActive }?.id
            val resolvedAccounts: List<TelegramAccount>
            val resolvedActiveAccountId: String
            when {
                resolvedAccount != null -> {
                    val extras = persistedAccounts.filterNot {
                        it.id == resolvedAccount.id ||
                            (resolvedAccount.username.isNotBlank() && it.username.equals(resolvedAccount.username, ignoreCase = true))
                    }
                    val activeExtraId = activePersistedId?.takeIf { aid ->
                        aid != resolvedAccount.id && extras.any { it.id == aid }
                    }
                    if (activeExtraId != null) {
                        resolvedActiveAccountId = activeExtraId
                        resolvedAccounts = listOf(resolvedAccount.copy(slotIndex = 0, isActive = false)) +
                            extras.mapIndexed { idx, acc -> acc.copy(slotIndex = idx + 1, isActive = acc.id == activeExtraId) }
                    } else {
                        resolvedActiveAccountId = resolvedAccount.id
                        resolvedAccounts = listOf(resolvedAccount.copy(slotIndex = 0, isActive = true)) +
                            extras.mapIndexed { idx, acc -> acc.copy(slotIndex = idx + 1, isActive = false) }
                    }
                }
                persistedAccounts.isNotEmpty() -> {
                    resolvedAccounts = persistedAccounts
                    resolvedActiveAccountId = activePersistedId ?: persistedAccounts.first().id
                }
                else -> {
                    resolvedAccounts = emptyList()
                    resolvedActiveAccountId = ""
                }
            }

            val applyProfile = profileEpoch.get() == capturedProfileEpoch ||
                prev.accounts.isEmpty() ||
                prev.isAuthenticated != liveAuthenticated
            var next = prev.copy(
                accounts = if (applyProfile) resolvedAccounts else prev.accounts,
                activeAccountId = if (applyProfile) resolvedActiveAccountId else prev.activeAccountId,
                storageCacheMb = cacheMb,
            )

            val contactsParsed = serverContactsParsed
            if (contactsParsed != null && contactsEpoch.get() == capturedContactsEpoch) {
                next = next.copy(serverContacts = contactsParsed)
            }
            val sessionsParsed = serverSessionsParsed
            if (sessionsParsed != null && sessionsEpoch.get() == capturedSessionsEpoch) {
                next = next.copy(serverSessions = sessionsParsed)
            }

            // Contract #4: wallet.status -> hasWallet, balanceTon (String), address, starsBalance
            if (walletResp != null) {
                val hasWallet = walletResp!!.optBoolean("hasWallet", false)
                val balanceTonStr = walletResp!!.optNonNullString("balanceTon", "")
                val balanceTon = balanceTonStr.toDoubleOrNull()
                    ?: (walletResp!!.optLong("balanceNanotons", 0L).toDouble() / 1_000_000_000.0)
                val collectibles = parseWalletCollectibles(walletCollectiblesResp)
                next = next.copy(
                    tonWallet = next.tonWallet.copy(
                        initialized = hasWallet,
                        addressFriendly = if (hasWallet) walletResp!!.optNonNullString("address", next.tonWallet.addressFriendly) else "",
                        tonBalance = if (hasWallet) balanceTon else 0.0,
                        starsBalance = walletResp!!.optLong("starsBalance", 0L),
                        collectibles = collectibles,
                    ),
                )
            }

            // Contract #12: fabushiMiniapp.{bootstrap,status,countries}
            if (dharmaBootstrapResp != null || dharmaStatusResp != null || dharmaCountriesResp != null) {
                val profile = dharmaBootstrapResp?.optJSONObject("profile")
                val dharmaState = dharmaStatusResp?.optJSONObject("dharmaState")
                val parsedCountries = parseDharmaCountries(dharmaCountriesResp)
                val totalOfferings = profile?.optLong("total_transfer_count", -1L)?.takeIf { it >= 0L }
                    ?: dharmaState?.optLong("totalOfferings", next.globalDharma.totalGlobalOfferings)
                    ?: next.globalDharma.totalGlobalOfferings
                val meritPoints = dharmaState?.optLong("meritPoints", next.globalDharma.myMeritPoints)
                    ?: next.globalDharma.myMeritPoints
                val wheelSpins = dharmaState?.optLong("wheelRotations", next.globalDharma.prayerWheelSpins)
                    ?: next.globalDharma.prayerWheelSpins
                val practiceMins = profile?.optInt("total_practice_minutes", -1)?.takeIf { it >= 0 }
                    ?: dharmaState?.optInt("totalPracticeMinutes", next.globalDharma.practiceMinutesTotal)
                    ?: next.globalDharma.practiceMinutesTotal
                next = next.copy(
                    globalDharma = next.globalDharma.copy(
                        countries = if (parsedCountries.isNotEmpty()) parsedCountries else next.globalDharma.countries,
                        totalGlobalOfferings = totalOfferings,
                        myMeritPoints = meritPoints,
                        prayerWheelSpins = wheelSpins,
                        practiceMinutesTotal = practiceMins,
                    ),
                )
            }

            // Contract #2: magpie.providers hydration
            if (magpieProvidersResp != null) {
                next = next.copy(magpieGateway = applyMagpieProvidersResponse(next.magpieGateway, magpieProvidersResp!!))
            }

            // Hermes hydration (zero fake defaults)
            if (hermesSessionsResp != null || hermesMemoryResp != null || hermesSkillsResp != null ||
                hermesCronResp != null || hermesKanbanResp != null || hermesApprovalsResp != null
            ) {
                next = next.copy(
                    hermesStudio = parseHermesStudioState(
                        current = next.hermesStudio,
                        sessionsResp = hermesSessionsResp,
                        memoryResp = hermesMemoryResp,
                        skillsResp = hermesSkillsResp,
                        cronResp = hermesCronResp,
                        kanbanResp = hermesKanbanResp,
                        approvalsResp = hermesApprovalsResp,
                    ),
                )
            }

            // Mika status (never lie available=true when bridge is absent)
            val mikaAvailable = mikaBridge?.currentSnapshot()?.available
                ?: mikaResp?.optBoolean("available", false)
                ?: false
            if (mikaBridge == null) {
                next = next.copy(mikaSnapshot = next.mikaSnapshot.copy(available = mikaAvailable))
            }

            // Contract #16: Computers (real server computers + genuine local-android-mika)
            var nextComputer = next.cloudComputer
            if (computersEpoch.get() == capturedComputersEpoch) {
                val mergedNodes = mergeComputerNodes(
                    localNodesResp = localNodesResp,
                    serverNodes = serverComputersParsed,
                    localMikaOnline = mikaAvailable,
                )
                nextComputer = nextComputer.copy(
                    nodes = mergedNodes,
                    selectedNodeId = nextComputer.selectedNodeId.takeIf { sel ->
                        sel.isNotBlank() && mergedNodes.any { it.id == sel }
                    } ?: mergedNodes.firstOrNull()?.id.orEmpty(),
                )
            }
            val assistResp = serverAssistResp
            if (assistResp != null && assistResp.has("assist_id") && assistEpoch.get() == capturedAssistEpoch) {
                nextComputer = nextComputer.copy(
                    assistConfig = RemoteAssistConfigUi(
                        assistId = assistResp.optNonNullString("assist_id", ""),
                        allowAssist = assistResp.optBoolean("allow_assist", false),
                        codeMode = assistResp.optNonNullString("code_mode", "temporary"),
                        currentCode = assistResp.optNonNullString("current_code", ""),
                    ),
                )
            }
            val streamObj = streamResp
            if (streamObj != null && streamObj.has("codec")) {
                nextComputer = nextComputer.copy(
                    streamSettings = RemoteStreamSettingsUi(
                        codec = streamObj.optNonNullString("codec", "auto"),
                        targetFps = streamObj.optInt("target_fps", 60),
                        quality = streamObj.optNonNullString("quality", "auto"),
                        colorMode = streamObj.optNonNullString("color_mode", "yuv420"),
                        hdr = streamObj.optBoolean("hdr", false),
                        audioEnabled = streamObj.optBoolean("audio_enabled", true),
                        micPassthrough = streamObj.optBoolean("mic_passthrough", false),
                        privacyScreen = streamObj.optBoolean("privacy_screen", false),
                        displayIndex = streamObj.optInt("display_index", 0),
                    ),
                )
            }
            val actionBusObj = actionBusCatsResp
            if (actionBusObj != null) {
                nextComputer = nextComputer.copy(
                    actionBusCategoryCount = actionBusObj.optInt("total", nextComputer.actionBusCategoryCount),
                )
            }
            val remoteSessionsParsed = serverRemoteSessionsParsed
            if (remoteSessionsParsed != null && remoteSessionsEpoch.get() == capturedRemoteSessionsEpoch) {
                nextComputer = nextComputer.copy(remoteSessions = remoteSessionsParsed)
            }
            val mcpGrantsObj = serverMcpGrantsResp
            if (mcpGrantsObj != null && mcpGrantsEpoch.get() == capturedMcpGrantsEpoch) {
                nextComputer = nextComputer.copy(mcpGrants = parseMcpGrants(mcpGrantsObj))
            }
            next = next.copy(cloudComputer = nextComputer)

            val envObj = vaultEnvResp?.optJSONObject("envelope")
            if (envObj != null) {
                next = next.copy(
                    userVault = next.userVault.copy(
                        initialized = true,
                        kdfAlg = envObj.optNonNullString("kdf_alg", "split_key_v2"),
                        keyVersion = envObj.optInt("key_version", 2),
                    ),
                )
            }
            next = applyAutoWhatsNewIfEligible(next)
            next = next.copy(
                availableModels = computeAvailableModels(next),
                syncStatusLabel = if (liveAuthenticated) "信息" else "信息（离线）",
                syncBannerText = null,
                isRefreshingChats = false,
            )
            next
        }
        refreshCustomThemes()
        if (_state.value.isAuthenticated) {
            refreshServerStories()
        }
        billingCommunityController.refreshOrcaInbox()
    }

    private fun scheduleTopChatsPrefetch(capturedGen: Long) {
        prefetchTopChatsJob?.cancel()
        prefetchTopChatsJob = viewModelScope.launch {
            delay(1_500L)
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val cur = _state.value
            if (!cur.isAuthenticated || cur.subScreen != TelegramSubScreen.HOME) return@launch
            val candidates = cur.chats
                .filter { !it.isArchived && !it.isSecretChat && it.kind != ConversationKind.SECRET }
                .mapNotNull { ch -> ch.id.toLongOrNull()?.let { ch.id to it } }
                .filter { (cid, _) -> cur.messagesByChat[cid].isNullOrEmpty() && prefetchedChatIds.add(cid) }
                .take(3)
            for ((cid, numId) in candidates) {
                if (!generationFence.isCurrent(capturedGen) || !_state.value.isAuthenticated) break
                fetchServerMessagesForChat(cid, numId, limit = 30, markReadAfterLoad = false, trackLoading = false)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Navigation, Multi-Account & Rust Argon2id Passcode Gate (Contract #8, #9)
    // ------------------------------------------------------------------------

    fun navigateTo(screen: TelegramSubScreen, settingsPage: TelegramSettingsPage = TelegramSettingsPage.OVERVIEW) {
        if (screen == TelegramSubScreen.MIKA_WORKSPACE || screen == TelegramSubScreen.CLOUD_COMPUTER) refreshMikaSnapshot()
        if (screen == TelegramSubScreen.CONTACTS && _state.value.isAuthenticated) refreshContacts()
        if (screen == TelegramSubScreen.BOTFATHER) {
            if (_state.value.isAuthenticated) refreshServerBots()
            billingCommunityController.refreshOrcaInbox()
        }
        if (screen == TelegramSubScreen.MARKETPLACE && _state.value.isAuthenticated) refreshMarketplace()
        if (screen == TelegramSubScreen.USAGE_CREDITS && _state.value.isAuthenticated) refreshUsageAndCredits()
        if (screen == TelegramSubScreen.ROUTINES_TASKS && _state.value.isAuthenticated) refreshRoutinesAndTasks()
        if (screen == TelegramSubScreen.COMMUNITY) {
            refreshCommunityFeeds()
            loadCommunityFeed(_state.value.communityState.activeFeedUri)
            refreshCommunityBots()
            refreshCommunityLists()
            if (_state.value.isAuthenticated) {
                refreshCommunityNotifications()
                refreshCommunityBookmarks()
            }
        }
        if (screen == TelegramSubScreen.BILLING_SUBSCRIPTIONS) {
            refreshBillingOverview()
            if (_state.value.isAuthenticated) {
                refreshBudgets()
                refreshApiKeys()
                refreshByokProviders()
                refreshUsageAndCredits()
            }
        }
        if (screen == TelegramSubScreen.CONTENT_HUB) {
            loadCatalog(_state.value.contentHubState.activeCategory)
            if (_state.value.isAuthenticated) refreshCreations()
        }
        if (screen == TelegramSubScreen.ORCA_WORKSPACE) {
            if (_state.value.isAuthenticated) {
                refreshRoutinesAndTasks()
                refreshServerBots()
            }
            refreshMikaSnapshot()
            billingCommunityController.refreshOrcaInbox()
        }
        if (screen == TelegramSubScreen.CLOUD_COMPUTER && _state.value.isAuthenticated) {
            refreshComputers()
            refreshRemoteAssist()
            refreshRemoteSessions()
            refreshMcpGrants()
        }
        if (screen == TelegramSubScreen.SETTINGS) {
            if (_state.value.isAuthenticated) refreshSessions()
            if (settingsPage == TelegramSettingsPage.CHAT_THEMES) refreshCustomThemes()
            refreshLocalMediaCacheMbAsync()
        }
        _state.update {
            it.copy(
                subScreen = screen,
                settingsPage = settingsPage,
                selectedChatIds = emptySet(),
                composerAttachmentSheetOpen = false,
                workspaceDrawerOpen = false,
            )
        }
    }

    fun openSettingsPage(page: TelegramSettingsPage) {
        if (page == TelegramSettingsPage.DEVICES_SESSIONS && _state.value.isAuthenticated) {
            refreshSessions()
        }
        if (page == TelegramSettingsPage.CHAT_THEMES) {
            refreshCustomThemes()
        }
        if (page == TelegramSettingsPage.DATA_STORAGE || page == TelegramSettingsPage.OVERVIEW) {
            refreshLocalMediaCacheMbAsync()
        }
        _state.update { it.copy(subScreen = TelegramSubScreen.SETTINGS, settingsPage = page) }
    }

    fun setComposerAttachmentSheetOpen(open: Boolean) {
        _state.update { it.copy(composerAttachmentSheetOpen = open) }
    }

    fun switchAccount(accountId: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val expectedGen = rustAccountGeneration.get()
                hostRequestResult(
                    "telegram.auth.accountSwitch",
                    JSONObject()
                        .put("accountId", accountId)
                        .put("expectedGeneration", expectedGen),
                )
            }
            if (result.isFailure) {
                postBanner("切换账号失败：${result.exceptionOrNull()?.message ?: "状态已过期"}")
                return@launch
            }
            val resp = result.getOrNull()
            rustAccountGeneration.set(resp?.optLong("generation", rustAccountGeneration.get() + 1L) ?: (rustAccountGeneration.get() + 1L))
            generationFence.advance()
            searchEpoch.incrementAndGet()
            phase2DeferredJob?.cancel()
            phase2DeferredJob = null
            prefetchTopChatsJob?.cancel()
            prefetchTopChatsJob = null
            agentResilienceController.bumpEpochAsync("account")
            alipayAutoPollJob?.cancel()
            alipayAutoPollJob = null
            marketplaceOAuthPollJob?.cancel()
            marketplaceOAuthPollJob = null
            typingTimeoutJobs.values.forEach { it.cancel() }
            typingTimeoutJobs.clear()
            disconnectServerWebSocket()
            clearInFlightGuards()
            agentResilienceController.onAccountReset()
            mediaVoiceController.onAccountReset()
            billingCommunityController.onAccountReset()
            chatPtsMap.clear()
            mikaRunStepTimestamps.clear()

            _state.update { current ->
                val target = current.accounts.firstOrNull { it.id == accountId }
                val label = target?.displayName?.ifBlank { target.username } ?: accountId
                buildCleanInitialState().copy(
                    // Preserve ONLY device-level settings + account identity/auth state;
                    // every account-scoped field (tokens, vault, tasks, wallet, browser, chats,
                    // localCardsByChat, mediaCacheById, billing, community, etc.) resets cleanly.
                    serverEndpoint = current.serverEndpoint,
                    proxyEnabled = current.proxyEnabled,
                    proxyHost = current.proxyHost,
                    themeSettings = current.themeSettings,
                    uiLanguage = current.uiLanguage,
                    showTranslateButton = current.showTranslateButton,
                    autoTranslateChannels = current.autoTranslateChannels,
                    powerSavingThreshold = current.powerSavingThreshold,
                    inAppSoundsEnabled = current.inAppSoundsEnabled,
                    passcodeConfigured = current.passcodeConfigured,
                    biometricUnlockEnabled = current.biometricUnlockEnabled,
                    isLocked = current.isLocked,
                    storageCacheMb = current.storageCacheMb,
                    mikaSnapshot = current.mikaSnapshot,
                    selectedReasoningEffort = current.selectedReasoningEffort,
                    whatsNewVisible = current.whatsNewVisible,
                    splitPaneRailCollapsed = current.splitPaneRailCollapsed,
                    accounts = current.accounts.map { it.copy(isActive = it.id == accountId) },
                    activeAccountId = accountId,
                    isAuthenticated = current.isAuthenticated,
                    offlineLocalMode = current.offlineLocalMode,
                    syncStatusLabel = if (current.isAuthenticated) "信息" else if (current.offlineLocalMode) "信息（本地）" else "信息（离线）",
                    toastBanner = "已切换至账号：$label",
                )
            }
            if (_state.value.isAuthenticated) {
                refreshAllFromHost()
            }
        }
    }

    fun addAccount(displayName: String, phone: String, username: String) {
        val cleanName = displayName.trim()
        val cleanUser = username.trim().let { if (it.isBlank()) "" else if (it.startsWith("@")) it else "@$it" }
        val cleanPhone = phone.trim() // K-F18: NEVER fabricate "+86 138 0000 100x"
        if (cleanName.isBlank() && cleanUser.isBlank()) {
            postBanner("请输入有效的账号名称或用户名")
            return
        }
        if (_state.value.accounts.size >= 4) {
            postBanner("Telegram Android 最多支持同时登录 4 个账号")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val addRes = hostRequestResult(
                    "telegram.auth.accountAdd",
                    JSONObject()
                        .put("displayName", cleanName.ifBlank { cleanUser.trimStart('@') })
                        .put("phone", cleanPhone)
                        .put("username", cleanUser),
                )
                if (addRes.isSuccess) {
                    hostRequestResult("telegram.auth.accountsList").getOrNull()
                        ?.optLong("generation")
                        ?.takeIf { it > 0L }
                        ?.let { rustAccountGeneration.set(it) }
                }
                addRes
            }
            result.onSuccess { resp ->
                val accId = resp.optNonNullString("accountId").ifBlank { "acc-${UUID.randomUUID().toString().take(8)}" }
                generationFence.advance()
                _state.update { current ->
                    val newAcc = TelegramAccount(
                        id = accId,
                        slotIndex = current.accounts.size,
                        displayName = cleanName.ifBlank { cleanUser.trimStart('@') },
                        username = cleanUser,
                        phone = cleanPhone,
                        bio = "",
                        isActive = true,
                        isPremium = false,
                        statusText = "",
                    )
                    current.copy(
                        activeAccountId = newAcc.id,
                        accounts = current.accounts.map { it.copy(isActive = false) } + newAcc,
                        toastBanner = "已添加账号 ${newAcc.displayName}",
                    )
                }
            }.onFailure { err ->
                postBanner("添加账号失败：${err.message ?: "请先登录服务器账号"}")
            }
        }
    }

    fun configurePasscode(passcode: String) {
        val clean = passcode.trim()
        if (clean.length < 4) {
            postBanner("密码锁至少需要 4 位字符")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.auth.passcodeSet",
                    JSONObject().put("passcode", clean),
                )
            }
            result.onSuccess {
                // K-F24: Never store plaintext PIN in SharedPreferences; store only non-secret boolean flag
                prefs.edit()
                    .remove("passcode_pin")
                    .putBoolean("passcode_enabled", true)
                    .apply()
                _state.update {
                    it.copy(
                        passcodeConfigured = true,
                        isLocked = false,
                        passcodeError = null,
                        toastBanner = "本地密码锁已通过 Argon2id 安全保存",
                    )
                }
            }.onFailure { err ->
                postBanner("设置密码锁失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun disablePasscode() {
        prefs.edit()
            .remove("passcode_pin")
            .putBoolean("passcode_enabled", false)
            .apply()
        _state.update {
            it.copy(
                passcodeConfigured = false,
                isLocked = false,
                passcodeError = null,
                toastBanner = "本地密码锁已关闭",
            )
        }
    }

    fun lockAppNow() {
        if (!_state.value.passcodeConfigured) {
            // Never auto-set "0000"
            postBanner("请先在隐私与安全设置中配置密码锁")
        } else {
            _state.update { it.copy(isLocked = true, passcodeError = null) }
        }
    }

    private fun applyAutoWhatsNewIfEligible(cur: TelegramUiState): TelegramUiState {
        if (!whatsNewAutoPromptEvaluated && (cur.isAuthenticated || cur.offlineLocalMode) && !cur.isLocked) {
            whatsNewAutoPromptEvaluated = true
            val seenVersion = prefs.getString("whats_new_seen_version", null)
            if (seenVersion != FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION) {
                return cur.copy(whatsNewVisible = true)
            }
        }
        return cur
    }

    suspend fun verifyPasscode(passcodeInput: String): Boolean {
        if (!passcodeVerifyInFlight.compareAndSet(false, true)) return false
        _state.update { it.copy(passcodeVerifying = true, passcodeError = null) }
        var ok = false
        var errorMsg: String? = null
        try {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.auth.passcodeVerify",
                    JSONObject().put("passcode", passcodeInput),
                )
            }
            ok = result.getOrNull()?.optBoolean("valid", false) == true
            if (!ok) {
                errorMsg = result.exceptionOrNull()?.message ?: "密码不正确，请重试"
            }
            return ok
        } finally {
            passcodeVerifyInFlight.set(false)
            _state.update { cur ->
                if (ok) {
                    applyAutoWhatsNewIfEligible(
                        cur.copy(isLocked = false, passcodeVerifying = false, passcodeError = null),
                    )
                } else {
                    cur.copy(
                        passcodeVerifying = false,
                        passcodeError = errorMsg ?: cur.passcodeError,
                    )
                }
            }
        }
    }

    fun unlockViaBiometricSuccess() {
        _state.update { cur ->
            applyAutoWhatsNewIfEligible(
                cur.copy(isLocked = false, passcodeVerifying = false, passcodeError = null),
            )
        }
    }

    // ------------------------------------------------------------------------
    // Theme, Appearance, Cache, Profile, Sessions & Persisted Settings
    // ------------------------------------------------------------------------

    fun updateThemeSettings(transform: (TelegramThemeSettings) -> TelegramThemeSettings) {
        _state.update { current ->
            val updated = transform(current.themeSettings).let { raw ->
                raw.copy(
                    bubbleCornerRadiusDp = raw.bubbleCornerRadiusDp.coerceIn(4, 18),
                    messageFontSizeSp = raw.messageFontSizeSp.coerceIn(12, 22),
                    wallpaperDimPercent = raw.wallpaperDimPercent.coerceIn(0, 80),
                    backdropStrength = raw.backdropStrength.coerceIn(0f, 1f),
                )
            }
            prefs.edit()
                .putString("theme_preset", updated.preset.wire)
                .putLong("custom_accent", updated.customAccentArgb)
                .putBoolean("custom_dark", updated.customDark)
                .putInt("bubble_radius", updated.bubbleCornerRadiusDp)
                .putInt("font_size", updated.messageFontSizeSp)
                .putString("wallpaper_style", updated.wallpaperStyle.wire)
                .putInt("wallpaper_dim", updated.wallpaperDimPercent)
                .putString("backdrop_scene", updated.backdropScene.wire)
                .putFloat("backdrop_strength", updated.backdropStrength)
                .putString("message_color_mode", updated.messageColorMode.wire)
                .putLong("custom_message_color", updated.customMessageColorArgb)
                .putBoolean("chat_show_thinking", updated.chatDetails.showThinkingSteps)
                .putBoolean("chat_show_memory", updated.chatDetails.showMemoryChanges)
                .putBoolean("chat_collapse_plans", updated.chatDetails.collapseCompletedPlans)
                .putBoolean("chat_see_through_bubbles", updated.chatDetails.seeThroughBubbles)
                .putBoolean("chat_haptics_enabled", updated.chatDetails.hapticsEnabled)
                .putBoolean("chat_reduced_motion", updated.chatDetails.reducedMotion)
                .putString("active_custom_theme_id", updated.activeCustomThemeId ?: "")
                .putString("custom_theme_appearance", updated.customThemeAppearance ?: "")
                .putString(
                    "custom_theme_palette_json",
                    if (updated.customThemePalette.isEmpty()) "" else JSONObject(updated.customThemePalette).toString(),
                )
                .apply()
            current.copy(themeSettings = updated)
        }
    }

    fun toggleQuickNightMode() {
        updateThemeSettings { current ->
            val isApple = current.preset in setOf(
                TelegramThemePreset.APPLE_DAY,
                TelegramThemePreset.APPLE_NIGHT,
                TelegramThemePreset.APPLE_TINTED,
            )
            val nextPreset = when {
                isApple && current.isDarkEffective -> TelegramThemePreset.APPLE_DAY
                isApple -> TelegramThemePreset.APPLE_NIGHT
                current.isDarkEffective -> TelegramThemePreset.DAY_BLUE
                else -> TelegramThemePreset.NIGHT
            }
            current.copy(preset = nextPreset, customDark = nextPreset.isDark)
        }
    }

    fun configureServerEndpoint(endpoint: String, proxyEnabled: Boolean, proxyHost: String) {
        val cleanEndpoint = endpoint.trim().trimEnd('/').ifBlank { DEFAULT_DESKTOP_SERVER_URL }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.configureEndpoint",
                    JSONObject()
                        .put("endpoint", cleanEndpoint)
                        .put("proxyEnabled", proxyEnabled)
                        .put("proxyHost", proxyHost),
                )
            }
            result.onSuccess {
                prefs.edit().putString("server_endpoint", cleanEndpoint).apply()
                _state.update {
                    it.copy(
                        serverEndpoint = cleanEndpoint,
                        proxyEnabled = proxyEnabled,
                        proxyHost = proxyHost,
                        toastBanner = "服务器同步节点已更新：$cleanEndpoint",
                    )
                }
            }.onFailure { err ->
                postBanner("更新服务器节点失败：${err.message ?: "无效地址"}")
            }
        }
    }

    fun clearLocalMediaCache() = mediaVoiceController.clearLocalMediaCache()

    fun updateProfile(displayName: String, username: String, bio: String) {
        val cleanName = displayName.trim()
        val cleanUsernameRaw = username.trim().trimStart('@')
        val cleanBio = bio.trim()
        val cleanUserFormatted = if (cleanUsernameRaw.isBlank()) "" else "@$cleanUsernameRaw"
        profileEpoch.incrementAndGet()
        var prevActiveAccount: TelegramAccount? = null

        _state.update { current ->
            prevActiveAccount = current.accounts.firstOrNull { it.id == current.activeAccountId }
            current.copy(
                accounts = current.accounts.map { acc ->
                    if (acc.id == current.activeAccountId) {
                        acc.copy(
                            displayName = cleanName.ifBlank { acc.displayName },
                            username = cleanUserFormatted.ifBlank { acc.username },
                            bio = cleanBio,
                        )
                    } else acc
                },
            )
        }

        if (_state.value.isAuthenticated) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val payload = JSONObject()
                if (cleanName.isNotBlank()) payload.put("firstName", cleanName)
                if (cleanUsernameRaw.isNotBlank()) payload.put("username", cleanUsernameRaw)
                payload.put("bio", cleanBio)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.updateProfile", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val srvFirst = resp.optNonNullString("first_name").ifBlank { cleanName }
                    val srvUser = resp.optNonNullString("username").ifBlank { cleanUsernameRaw }
                    val srvBio = resp.optNonNullString("bio", cleanBio)
                    _state.update { current ->
                        current.copy(
                            accounts = current.accounts.map { acc ->
                                if (acc.id == current.activeAccountId) {
                                    acc.copy(
                                        displayName = srvFirst.ifBlank { acc.displayName },
                                        username = if (srvUser.isNotBlank()) "@${srvUser.trimStart('@')}" else acc.username,
                                        bio = srvBio,
                                    )
                                } else acc
                            },
                            toastBanner = "个人资料已保存同步",
                        )
                    }
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        val rollback = prevActiveAccount
                        _state.update { current ->
                            val restored = if (rollback != null) {
                                current.accounts.map { acc -> if (acc.id == rollback.id) rollback else acc }
                            } else current.accounts
                            current.copy(accounts = restored, toastBanner = "更新个人资料失败：${err.message}")
                        }
                    }
                }
            }
        } else {
            postBanner("个人资料已在本地更新")
        }
    }

    fun refreshSessions() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = sessionsEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listSessions")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val parsed = parseServerSessions(resp)
                _state.update { cur ->
                    if (sessionsEpoch.get() != capturedEpoch) cur else cur.copy(serverSessions = parsed)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("获取登录设备列表失败：${err.message}")
                }
            }
        }
    }

    fun revokeSession(sessionId: String) {
        if (sessionId.isBlank() || !_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        sessionsEpoch.incrementAndGet()
        var removedItem: ServerSessionItem? = null
        _state.update { cur ->
            removedItem = cur.serverSessions.firstOrNull { it.sessionId == sessionId }
            cur.copy(serverSessions = cur.serverSessions.filterNot { s -> s.sessionId == sessionId })
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.revokeSession", JSONObject().put("sessionId", sessionId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                postBanner("已注销设备会话")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val itemToRestore = removedItem
                    _state.update { cur ->
                        val nextSessions = if (itemToRestore != null && cur.serverSessions.none { it.sessionId == itemToRestore.sessionId }) {
                            cur.serverSessions + itemToRestore
                        } else cur.serverSessions
                        cur.copy(serverSessions = nextSessions, toastBanner = "注销会话失败：${err.message}")
                    }
                }
            }
        }
    }

    fun revokeOtherSessions() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        sessionsEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.revokeOtherSessions")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        serverSessions = cur.serverSessions.filter { it.isCurrent },
                        toastBanner = "已注销所有其他设备会话",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("批量注销失败：${err.message}")
                }
            }
        }
    }

    fun updateLanguageAndTranslate(language: String, showTranslateButton: Boolean, autoTranslate: Boolean) {
        val normalized = normalizeLanguageCode(language)
        prefs.edit()
            .putString("ui_language", normalized)
            .putBoolean("show_translate_button", showTranslateButton)
            .putBoolean("auto_translate_channels", autoTranslate)
            .apply()
        _state.update {
            it.copy(
                uiLanguage = normalized,
                showTranslateButton = showTranslateButton,
                autoTranslateChannels = autoTranslate,
                toastBanner = "语言与翻译偏好已更新 ($normalized)",
            )
        }
    }

    fun updatePowerAndNotificationPrefs(powerThreshold: Int, inAppSounds: Boolean) {
        val bounded = powerThreshold.coerceIn(5, 80)
        prefs.edit()
            .putInt("power_saving_threshold", bounded)
            .putBoolean("in_app_sounds_enabled", inAppSounds)
            .apply()
        _state.update {
            it.copy(powerSavingThreshold = bounded, inAppSoundsEnabled = inAppSounds)
        }
    }

    // ------------------------------------------------------------------------
    // Stories, Folders, Global Search & Server-Persisted Anti-Flicker Chat Flags
    // ------------------------------------------------------------------------

    fun openStory(storyId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            hostRequestResult("telegram.messaging.viewStory", JSONObject().put("storyId", storyId))
        }
        _state.update { current ->
            current.copy(
                viewingStoryId = storyId,
                stories = current.stories.map { if (it.id == storyId) it.copy(viewed = true, viewCount = it.viewCount + 1) else it },
            )
        }
    }

    fun closeStory() {
        _state.update { it.copy(viewingStoryId = null) }
    }

    fun createStory(headline: String, caption: String, gradientIndex: Int) {
        val cleanHeadline = headline.trim()
        val cleanCaption = caption.trim()
        if (cleanHeadline.isBlank() && cleanCaption.isBlank()) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.messaging.createStory",
                    JSONObject().put("headline", cleanHeadline).put("caption", cleanCaption),
                )
            }
            result.onSuccess { resp ->
                val storyId = resp.optNonNullString("storyId").ifBlank { "story-${UUID.randomUUID().toString().take(8)}" }
                val newStory = TelegramStoryItem(
                    id = storyId,
                    authorId = actorId,
                    authorName = _state.value.activeAccount?.displayName ?: "我的动态",
                    avatarSeed = actorId,
                    headline = cleanHeadline,
                    caption = cleanCaption,
                    gradientIndex = gradientIndex,
                    isMine = true,
                    viewed = false,
                    viewCount = 0,
                    reactionsCount = 0,
                )
                _state.update { it.copy(stories = listOf(newStory) + it.stories, toastBanner = "24 小时快拍动态已发布") }
            }.onFailure { err ->
                postBanner("发布动态失败：${err.message}")
            }
        }
    }

    fun selectFolder(folderId: String) {
        _state.update { it.copy(selectedFolderId = folderId) }
    }

    fun toggleArchiveExpanded() {
        _state.update { it.copy(archiveExpanded = !it.archiveExpanded) }
    }

    fun refreshFolders() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = foldersEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.listFolders") }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val custom = parseServerFolders(resp)
                _state.update { cur ->
                    if (foldersEpoch.get() != capturedEpoch) cur
                    else cur.copy(folderTabs = TelegramFolderFilter.DEFAULT_BUILT_IN_TABS + custom)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun upsertCustomFolder(
        title: String,
        includeContacts: Boolean,
        includeBots: Boolean,
        includeGroups: Boolean,
        includeChannels: Boolean,
        excludeMuted: Boolean,
    ) {
        val clean = title.trim().ifBlank { return }
        foldersEpoch.incrementAndGet()
        if (_state.value.isAuthenticated) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val payload = JSONObject()
                    .put("title", clean)
                    .put("includeContacts", includeContacts)
                    .put("includeBots", includeBots)
                    .put("includeGroups", includeGroups)
                    .put("includeChannels", includeChannels)
                    .put("excludeMuted", excludeMuted)
                    .put("excludeRead", false)
                    .put("excludeArchived", true)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.saveFolder", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val folderObj = resp.optJSONObject("folder") ?: resp
                    val rawFolderId = folderObj.optLong("id").takeIf { it > 0L }?.toString()
                        ?: folderObj.optNullableString("id")
                        ?: "folder-${UUID.randomUUID().toString().take(6)}"
                    val folderId = if (rawFolderId.lowercase() in RESERVED_FOLDER_TAB_IDS) {
                        "custom-$rawFolderId"
                    } else rawFolderId
                    val folder = TelegramFolderTab(
                        id = folderId,
                        title = folderObj.optNonNullString("title", clean).ifBlank { clean },
                        icon = folderObj.optNullableString("icon"),
                        isBuiltIn = false,
                        includeContacts = includeContacts,
                        includeBots = includeBots,
                        includeGroups = includeGroups,
                        includeChannels = includeChannels,
                        excludeMuted = excludeMuted,
                    )
                    _state.update { cur ->
                        val updated = cur.folderTabs.filterNot { it.id == folder.id } + folder
                        cur.copy(folderTabs = updated, selectedFolderId = folder.id, toastBanner = "已保存分组「${folder.title}」")
                    }
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        postBanner("保存分组失败：${err.message}")
                    }
                }
            }
            return
        }

        val folder = TelegramFolderTab(
            id = "folder-${UUID.randomUUID().toString().take(6)}",
            title = clean,
            isBuiltIn = false,
            includeContacts = includeContacts,
            includeBots = includeBots,
            includeGroups = includeGroups,
            includeChannels = includeChannels,
            excludeMuted = excludeMuted,
        )
        _state.update { it.copy(folderTabs = it.folderTabs + folder, selectedFolderId = folder.id, toastBanner = "已创建分组「$clean」") }
    }

    fun deleteCustomFolder(folderId: String) {
        val numericId = folderId.toLongOrNull()
        foldersEpoch.incrementAndGet()
        var removedTab: TelegramFolderTab? = null
        var prevSelected = "all"
        _state.update { current ->
            removedTab = current.folderTabs.firstOrNull { !it.isBuiltIn && it.id == folderId }
            prevSelected = current.selectedFolderId
            val updated = current.folderTabs.filterNot { !it.isBuiltIn && it.id == folderId }
            current.copy(
                folderTabs = updated,
                selectedFolderId = if (current.selectedFolderId == folderId) "all" else current.selectedFolderId,
            )
        }
        if (_state.value.isAuthenticated && numericId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.deleteFolder", JSONObject().put("folderId", numericId))
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        val restore = removedTab
                        _state.update { cur ->
                            val nextTabs = if (restore != null && cur.folderTabs.none { it.id == restore.id }) {
                                cur.folderTabs + restore
                            } else cur.folderTabs
                            cur.copy(
                                folderTabs = nextTabs,
                                selectedFolderId = if (prevSelected == folderId) folderId else cur.selectedFolderId,
                                toastBanner = "删除分组失败：${err.message}",
                            )
                        }
                    }
                }
            }
        }
    }

    fun setGlobalSearch(active: Boolean, query: String = "", filter: GlobalSearchFilter = GlobalSearchFilter.CHATS) {
        if (!active || query.isBlank()) {
            searchEpoch.incrementAndGet()
        }
        _state.update {
            it.copy(
                globalSearchActive = active,
                globalSearchQuery = query,
                globalSearchFilter = filter,
                serverSearchResults = if (!active || query.isBlank()) emptyList() else it.serverSearchResults,
            )
        }
        if (active && query.isNotBlank()) {
            searchServerMessages(query, chatId = null, category = filter.name.lowercase())
        }
    }

    fun searchServerMessages(query: String, chatId: String? = null, category: String? = null) {
        val clean = query.trim()
        val capturedSearchEpoch = searchEpoch.incrementAndGet()
        if (clean.isBlank()) {
            _state.update { it.copy(serverSearchResults = emptyList()) }
            return
        }
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("query", clean)
            chatId?.toLongOrNull()?.let { params.put("chatId", it) }
            category?.takeIf { it.isNotBlank() }?.let { params.put("category", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.searchMessages", params)
            }
            if (!generationFence.isCurrent(capturedGen) || searchEpoch.get() != capturedSearchEpoch) return@launch
            result.onSuccess { resp ->
                val arr = resp.optJSONArray("messages")
                    ?: resp.optJSONArray("results")
                    ?: resp.optJSONArray("hits")
                    ?: resp.optJSONArray("value")
                    ?: JSONArray()
                val myUid = currentServerUserId
                val parsed = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val cid = obj.optLong("chat_id").takeIf { it > 0L }?.toString()
                            ?: chatId
                            ?: continue
                        parseServerMessageJson(obj, cid, myUid, readOutboxMaxId = 0L)?.let(::add)
                    }
                }
                _state.update { cur ->
                    if (searchEpoch.get() != capturedSearchEpoch) cur else cur.copy(serverSearchResults = parsed)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun toggleChatSelection(chatId: String) {
        _state.update { current ->
            val next = if (chatId in current.selectedChatIds) current.selectedChatIds - chatId else current.selectedChatIds + chatId
            current.copy(selectedChatIds = next)
        }
    }

    fun clearChatSelection() {
        _state.update { it.copy(selectedChatIds = emptySet()) }
    }

    /**
     * Anti-Flicker Rule 1–5:
     * Single-apply local update + inFlightPinChats guard + server POST /api/v1/chats/{id}/pin +
     * authoritative reconciliation on success + atomic rollback on failure. NEVER bitwise-OR isPinned.
     */
    fun togglePinChat(chatId: String) {
        val target = _state.value.chats.firstOrNull { it.id == chatId } ?: return
        chatsEpoch.incrementAndGet()
        val prevPinned = target.isPinned
        val nextPinned = !prevPinned
        val numericId = chatId.toLongOrNull()

        if (_state.value.isAuthenticated && numericId != null) {
            val entry = inFlightMutationSeq.incrementAndGet() to nextPinned
            inFlightPinChats[chatId] = entry
            applyLocalChatFlags(chatId, isPinned = nextPinned)
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.pinChat",
                        JSONObject().put("chatId", numericId).put("pinned", nextPinned),
                    )
                }
                if (result.isFailure && isUnauthorizedError(result.exceptionOrNull())) {
                    inFlightPinChats.remove(chatId, entry)
                    handleUnauthorizedSession(result.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
                if (!inFlightPinChats.remove(chatId, entry)) return@launch
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val authoritativePinned = resp.optBoolean("is_pinned", nextPinned)
                    val authoritativeMuted = if (resp.has("is_muted")) resp.optBoolean("is_muted") else null
                    val authoritativeArchived = if (resp.has("is_archived")) resp.optBoolean("is_archived") else null
                    applyLocalChatFlags(
                        chatId = chatId,
                        isPinned = authoritativePinned,
                        isMuted = authoritativeMuted,
                        isArchived = authoritativeArchived,
                        clearMuteUntil = authoritativeMuted == false,
                    )
                }.onFailure { err ->
                    applyLocalChatFlags(chatId, isPinned = prevPinned)
                    postBanner("置顶会话失败：${err.message ?: "网络异常"}")
                }
            }
        } else {
            applyLocalChatFlags(chatId, isPinned = nextPinned)
        }
    }

    fun toggleArchiveChat(chatId: String) {
        val target = _state.value.chats.firstOrNull { it.id == chatId } ?: return
        chatsEpoch.incrementAndGet()
        val prevArchived = target.isArchived
        val nextArchived = !prevArchived
        val numericId = chatId.toLongOrNull()

        if (_state.value.isAuthenticated && numericId != null) {
            val entry = inFlightMutationSeq.incrementAndGet() to nextArchived
            inFlightArchiveChats[chatId] = entry
            applyLocalChatFlags(chatId, isArchived = nextArchived)
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.archiveChat",
                        JSONObject().put("chatId", numericId).put("archived", nextArchived),
                    )
                }
                if (result.isFailure && isUnauthorizedError(result.exceptionOrNull())) {
                    inFlightArchiveChats.remove(chatId, entry)
                    handleUnauthorizedSession(result.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
                if (!inFlightArchiveChats.remove(chatId, entry)) return@launch
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val authoritative = resp.optBoolean("is_archived", nextArchived)
                    applyLocalChatFlags(chatId, isArchived = authoritative)
                    postBanner(if (authoritative) "已归档「${target.title}」" else "已从归档移出「${target.title}」")
                }.onFailure { err ->
                    applyLocalChatFlags(chatId, isArchived = prevArchived)
                    postBanner("归档操作失败：${err.message ?: "网络异常"}")
                }
            }
        } else {
            applyLocalChatFlags(chatId, isArchived = nextArchived)
            postBanner(if (nextArchived) "已归档「${target.title}」" else "已从归档移出「${target.title}」")
        }
    }

    fun toggleMuteChat(chatId: String) {
        val target = _state.value.chats.firstOrNull { it.id == chatId } ?: return
        chatsEpoch.incrementAndGet()
        val prevMuted = target.isMuted
        val prevMuteUntilMs = target.muteUntilMs
        val nextMuted = !prevMuted
        val numericId = chatId.toLongOrNull()

        if (_state.value.isAuthenticated && numericId != null) {
            val entry = inFlightMutationSeq.incrementAndGet() to nextMuted
            inFlightMuteChats[chatId] = entry
            applyLocalChatFlags(chatId, isMuted = nextMuted, clearMuteUntil = !nextMuted)
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.muteChat",
                        JSONObject().put("chatId", numericId).put("muted", nextMuted),
                    )
                }
                if (result.isFailure && isUnauthorizedError(result.exceptionOrNull())) {
                    inFlightMuteChats.remove(chatId, entry)
                    handleUnauthorizedSession(result.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
                if (!inFlightMuteChats.remove(chatId, entry)) return@launch
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val authoritative = resp.optBoolean("is_muted", nextMuted)
                    val muteUntil = if (authoritative && resp.has("mute_until_ms") && !resp.isNull("mute_until_ms")) {
                        resp.optLong("mute_until_ms")
                    } else null
                    applyLocalChatFlags(
                        chatId = chatId,
                        isMuted = authoritative,
                        muteUntilMs = muteUntil,
                        clearMuteUntil = !authoritative || muteUntil == null,
                    )
                }.onFailure { err ->
                    applyLocalChatFlags(
                        chatId = chatId,
                        isMuted = prevMuted,
                        muteUntilMs = prevMuteUntilMs,
                        clearMuteUntil = prevMuteUntilMs == null,
                    )
                    postBanner("静音操作失败：${err.message ?: "网络异常"}")
                }
            }
        } else {
            applyLocalChatFlags(chatId, isMuted = nextMuted, clearMuteUntil = !nextMuted)
        }
    }

    private fun applyLocalChatFlags(
        chatId: String,
        isPinned: Boolean? = null,
        isMuted: Boolean? = null,
        isArchived: Boolean? = null,
        muteUntilMs: Long? = null,
        clearMuteUntil: Boolean = false,
    ) {
        _state.update { current ->
            val updated = current.chats.map { chat ->
                if (chat.id == chatId) {
                    val nextMuted = isMuted ?: chat.isMuted
                    val nextMuteUntil = when {
                        clearMuteUntil || isMuted == false -> null
                        muteUntilMs != null -> muteUntilMs
                        else -> chat.muteUntilMs
                    }
                    chat.copy(
                        isPinned = isPinned ?: chat.isPinned,
                        isMuted = nextMuted,
                        isArchived = isArchived ?: chat.isArchived,
                        muteUntilMs = nextMuteUntil,
                    )
                } else chat
            }
            current.copy(chats = sortTelegramChats(updated), selectedChatIds = emptySet())
        }
    }

    fun toggleUnreadChat(chatId: String) {
        val target = _state.value.chats.firstOrNull { it.id == chatId } ?: return
        val markingRead = target.unreadCount > 0 || target.markedUnread
        if (markingRead) {
            _state.update { current ->
                val updated = current.chats.map { chat ->
                    if (chat.id == chatId) chat.copy(unreadCount = 0, markedUnread = false) else chat
                }
                current.copy(chats = updated, selectedChatIds = emptySet())
            }
            if (_state.value.isAuthenticated && chatId.toLongOrNull() != null) {
                markChatRead(chatId)
            }
        } else {
            markChatUnread(chatId, unread = true)
        }
    }

    fun markChatUnread(chatId: String, unread: Boolean) {
        val prevChat = _state.value.chats.firstOrNull { it.id == chatId }
        _state.update { current ->
            val updated = current.chats.map { chat ->
                if (chat.id == chatId) {
                    if (unread) chat.copy(markedUnread = true)
                    else chat.copy(unreadCount = 0, markedUnread = false)
                } else chat
            }
            current.copy(chats = updated, selectedChatIds = emptySet())
        }
        val numericChatId = chatId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        if (!unread) {
            markChatRead(chatId)
            return
        }
        chatsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.markChatUnread",
                    JSONObject().put("chatId", numericChatId).put("unread", true),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else if (prevChat != null) {
                    _state.update { cur ->
                        cur.copy(chats = cur.chats.map { if (it.id == chatId) it.copy(markedUnread = prevChat.markedUnread) else it })
                    }
                    postBanner("标记未读失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun markChatRead(chatId: String, maxId: Long? = null) {
        val numericChatId = chatId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        val resolvedMaxId = maxId
            ?: _state.value.messagesByChat[chatId]?.mapNotNull { it.id.toLongOrNull() }?.maxOrNull()
            ?: _state.value.chats.firstOrNull { it.id == chatId }?.readInboxMaxId?.takeIf { it > 0L }
            ?: 0L
        if (resolvedMaxId <= 0L) return
        chatsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.markRead",
                    JSONObject().put("chatId", numericChatId).put("maxId", resolvedMaxId),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val unread = resp.optInt("unread_count", 0)
                val readInbox = resp.optLong("read_inbox_max_id", resolvedMaxId)
                _state.update { cur ->
                    cur.copy(
                        chats = cur.chats.map { c ->
                            if (c.id == chatId) c.copy(unreadCount = unread, markedUnread = false, readInboxMaxId = readInbox) else c
                        },
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    // ------------------------------------------------------------------------
    // Opening & Creating Conversations (Group, Channel, Secret Chat, Direct)
    // ------------------------------------------------------------------------

    fun openChat(
        chatId: String,
        topicId: String? = null,
        provisionalTitle: String? = null,
        provisionalUsername: String? = null,
        provisionalIsBot: Boolean = false,
        provisionalAvatarShape: String? = null,
        provisionalAvatarColor: String? = null,
        provisionalPeerUserId: Long? = null,
        provisionalBio: String? = null,
        jumpToMessageId: String? = null,
        provisionalAvatarExpression: String? = null,
    ) {
        val targetChat = _state.value.chats.firstOrNull { it.id == chatId }
        val hadUnread = (targetChat?.unreadCount ?: 0) > 0
        val isSecret = targetChat?.isSecretChat == true || targetChat?.kind == ConversationKind.SECRET
        val nowMs = System.currentTimeMillis()
        _state.update { current ->
            val exists = current.chats.any { it.id == chatId }
            val updatedChats = if (exists) {
                current.chats.map {
                    if (it.id == chatId) {
                        it.copy(
                            unreadCount = 0,
                            markedUnread = false,
                            isBot = it.isBot || provisionalIsBot,
                            avatarShape = it.avatarShape ?: provisionalAvatarShape,
                            avatarColor = it.avatarColor ?: provisionalAvatarColor,
                            avatarExpression = it.avatarExpression ?: provisionalAvatarExpression,
                            peerUserId = it.peerUserId ?: provisionalPeerUserId,
                            peerBio = it.peerBio ?: provisionalBio,
                            username = it.username ?: provisionalUsername,
                        )
                    } else it
                }
            } else {
                val cleanHandle = provisionalUsername?.trim()?.trimStart('@')?.takeIf { it.isNotBlank() }
                val fallbackTitle = provisionalTitle?.trim()?.takeIf { it.isNotBlank() }
                    ?: cleanHandle
                    ?: if (provisionalIsBot) "Bot" else "Chat #$chatId"
                val provisional = TelegramChatItem(
                    id = chatId,
                    title = fallbackTitle,
                    subtitle = cleanHandle?.let { "@$it" } ?: "",
                    preview = provisionalBio?.trim().orEmpty(),
                    time = nowTimeLabel(nowMs),
                    kind = ConversationKind.DIRECT,
                    isBot = provisionalIsBot,
                    username = cleanHandle?.let { "@$it" },
                    avatarShape = provisionalAvatarShape,
                    avatarColor = provisionalAvatarColor,
                    avatarExpression = provisionalAvatarExpression,
                    peerUserId = provisionalPeerUserId,
                    peerBio = provisionalBio?.trim()?.takeIf { it.isNotEmpty() },
                    lastMessageAtMs = nowMs,
                )
                sortTelegramChats(listOf(provisional) + current.chats)
            }
            // R8: Flush transient streaming reveal overlay verbatim on chat switch
            current.copy(
                subScreen = TelegramSubScreen.CHAT,
                activeChatId = chatId,
                activeTopicId = topicId,
                chats = updatedChats,
                inChatSearchActive = false,
                inChatSearchQuery = "",
                inChatSearchState = InChatSearchState(),
                pendingJumpToMessageId = jumpToMessageId,
                replyTarget = null,
                editTarget = null,
                selectedChatIds = emptySet(),
                streamingRevealOverlayByMessage = emptyMap(),
                activeInlineBotResults = emptyList(),
            )
        }
        val numericId = chatId.toLongOrNull()
        if (isSecret) {
            // R3: Never hydrate/fetch cleartext cloud drafts for Secret Chats; verify tombstone & refresh E2EE state
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val destroyed = withContext(Dispatchers.IO) { agentResilienceController.isSecretChatDestroyed(chatId) }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                if (destroyed) {
                    agentResilienceController.handleSecretChatUpdatedWs(chatId, "destroyed")
                } else if (_state.value.isAuthenticated) {
                    agentResilienceController.refreshSecretChat(chatId)
                }
            }
            return
        }
        val capturedLocalDraftEpoch = chatDraftEpochFor(chatId).get()
        agentResilienceController.hydrateLocalDraft(
            accountId = _state.value.activeAccountId,
            chatId = chatId,
            capturedDraftEpoch = capturedLocalDraftEpoch,
            currentDraftEpoch = { chatDraftEpochFor(chatId).get() },
        )
        if (numericId != null) {
            agentResilienceController.hydrateLocalCards(numericId)
        }
        if (_state.value.isAuthenticated && numericId != null) {
            prefetchTopChatsJob?.cancel()
            val needsCacheHydration = _state.value.messagesByChat[chatId].isNullOrEmpty()
            if (needsCacheHydration) {
                _state.update { cur -> cur.copy(loadingMessagesChatIds = cur.loadingMessagesChatIds + chatId) }
                val capturedGen = generationFence.currentGeneration
                viewModelScope.launch {
                    hydrateCachedMessagesForChat(chatId, numericId, capturedGen, capturedLocalDraftEpoch)
                }
            }
            fetchServerMessagesForChat(chatId, numericId, markReadAfterLoad = hadUnread, trackLoading = true)
            fetchPinnedMessages(chatId, numericId)
            fetchServerDraft(chatId)
            val effectiveChat = _state.value.chats.firstOrNull { it.id == chatId }
            if (effectiveChat?.isForum == true || effectiveChat?.isBot == true || !_state.value.topicsByChat[chatId].isNullOrEmpty()) {
                refreshServerTopics(chatId)
            }
        }
    }

    private suspend fun hydrateCachedMessagesForChat(
        chatId: String,
        numericId: Long,
        capturedGen: Long,
        capturedDraftEpoch: Long,
    ) {
        val resp = withContext(Dispatchers.IO) {
            hostRequestResult(
                "telegram.server.getCachedMessages",
                JSONObject().put("chatId", numericId).put("limit", 50),
            ).getOrNull()
        } ?: return
        if (!generationFence.isCurrent(capturedGen)) return
        val myUid = currentServerUserId
        val chatSnapshot = _state.value.chats.firstOrNull { it.id == chatId }
        val readOutboxMaxId = chatSnapshot?.readOutboxMaxId ?: 0L
        val parsed = withContext(Dispatchers.IO) {
            val arr = resp.optJSONArray("messages") ?: return@withContext emptyList<TelegramMessageItem>()
            buildList<TelegramMessageItem> {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val item = parseServerMessageJson(m, chatId, myUid, readOutboxMaxId)
                    if (item != null) add(item)
                }
            }
        }
        val cachedDraftText = resp.optJSONObject("draft")?.optNonNullString("text").orEmpty()
        if (cachedDraftText.isNotBlank() && chatDraftEpochFor(chatId).get() == capturedDraftEpoch) {
            chatsWithServerDraft.add(chatId)
        }
        val cachedPins = buildList {
            val pinArr = resp.optJSONArray("pinnedMessages")
            if (pinArr != null) {
                for (i in 0 until pinArr.length()) {
                    val p = pinArr.optJSONObject(i) ?: continue
                    val pid = p.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: p.optLong("id").takeIf { it > 0L }?.toString()
                    if (pid != null) add(pid)
                }
            }
        }
        if (parsed.isEmpty() && cachedPins.isEmpty() && cachedDraftText.isBlank()) return
        if (!generationFence.isCurrent(capturedGen)) return
        _state.update { cur ->
            val existing = cur.messagesByChat[chatId].orEmpty()
            val nextMsgs = if (existing.isEmpty() && parsed.isNotEmpty()) {
                filterActiveDeleteTombstones(chatId, parsed).sortedWith(
                    compareBy<TelegramMessageItem> { it.timestampMs }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                )
            } else {
                existing
            }
            val canApplyDraft = chatDraftEpochFor(chatId).get() == capturedDraftEpoch
            val updatedChats = cur.chats.map { c ->
                if (c.id == chatId) {
                    val nextDraft = if (canApplyDraft && c.draftText.isEmpty() && cachedDraftText.isNotBlank()) cachedDraftText else c.draftText
                    val nextPins = if (c.pinnedMessageIds.isEmpty() && cachedPins.isNotEmpty() && !inFlightMessagePins.containsKey(chatId)) {
                        cachedPins
                    } else c.pinnedMessageIds
                    c.copy(draftText = nextDraft, pinnedMessageIds = nextPins)
                } else c
            }
            cur.copy(
                messagesByChat = if (nextMsgs.isNotEmpty()) cur.messagesByChat + (chatId to nextMsgs) else cur.messagesByChat,
                chats = updatedChats,
            )
        }
    }

    fun clearPendingJumpToMessage() {
        _state.update { it.copy(pendingJumpToMessageId = null) }
    }

    /**
     * Desktop-aligned resilient bot entry (`R5 / AC-5`):
     * Clicking ANY bot (owned, official, Mini App with `companionChatId == null`, or newly created)
     * opens its conversation immediately without silent no-ops or bouncing back to HOME.
     */
    fun openBotChat(bot: FabushiBotItem) {
        openBotChatInternal(bot, initialPromptToSend = null)
    }

    private fun openBotChatInternal(bot: FabushiBotItem, initialPromptToSend: String? = null) {
        val cleanPrompt = initialPromptToSend?.trim()?.takeIf { it.isNotEmpty() }
        val currentChats = _state.value.chats
        val existing = currentChats.firstOrNull { ch ->
            (bot.companionChatId != null && ch.id == bot.companionChatId.toString()) ||
                (bot.botUserId > 0L && ch.peerUserId == bot.botUserId) ||
                matchesBotUsername(ch.username, bot.username)
        }
        if (existing != null && (!existing.id.startsWith("bot:") || !_state.value.isAuthenticated)) {
            openChat(
                chatId = existing.id,
                provisionalTitle = bot.displayName.ifBlank { existing.title },
                provisionalUsername = bot.username.ifBlank { existing.username },
                provisionalIsBot = true,
                provisionalAvatarShape = bot.avatarShape.ifBlank { existing.avatarShape },
                provisionalAvatarColor = bot.avatarColor.ifBlank { existing.avatarColor },
                provisionalPeerUserId = bot.botUserId.takeIf { it > 0L } ?: existing.peerUserId,
                provisionalBio = bot.description.ifBlank { existing.peerBio },
                provisionalAvatarExpression = bot.avatarExpression ?: existing.avatarExpression,
            )
            if (cleanPrompt != null) {
                updateDraft(existing.id, cleanPrompt)
                enqueueOrSendMessage(existing.id, cleanPrompt)
            }
            return
        }
        val cid = bot.companionChatId?.takeIf { it > 0L }?.toString()
        if (cid != null) {
            openChat(
                chatId = cid,
                provisionalTitle = bot.displayName.ifBlank { bot.username },
                provisionalUsername = bot.username,
                provisionalIsBot = true,
                provisionalAvatarShape = bot.avatarShape.ifBlank { null },
                provisionalAvatarColor = bot.avatarColor.ifBlank { null },
                provisionalPeerUserId = bot.botUserId.takeIf { it > 0L },
                provisionalBio = bot.description.ifBlank { null },
                provisionalAvatarExpression = bot.avatarExpression,
            )
            if (cleanPrompt != null) {
                updateDraft(cid, cleanPrompt)
                enqueueOrSendMessage(cid, cleanPrompt)
            }
            return
        }
        openBotByUsername(
            username = bot.username,
            displayName = bot.displayName.ifBlank { bot.username },
            description = bot.description,
            botUserId = bot.botUserId.takeIf { it > 0L },
            avatarShape = bot.avatarShape.ifBlank { null },
            avatarColor = bot.avatarColor.ifBlank { null },
            avatarExpression = bot.avatarExpression,
            initialPromptToSend = cleanPrompt,
        )
    }

    fun handoffToBot(bot: FabushiBotItem, handoffPrompt: String) {
        openBotChatInternal(bot, initialPromptToSend = handoffPrompt.trim().takeIf { it.isNotEmpty() })
    }

    fun handoffToBotUsername(
        username: String,
        displayName: String,
        description: String = "",
        avatarShape: String? = null,
        avatarColor: String? = null,
        handoffPrompt: String = "",
    ) {
        openBotByUsername(
            username = username,
            displayName = displayName,
            description = description,
            avatarShape = avatarShape,
            avatarColor = avatarColor,
            initialPromptToSend = handoffPrompt.trim().takeIf { it.isNotEmpty() },
        )
    }

    private fun ensureBotMaterializationDeferred(
        provisionalId: String,
        cleanUsername: String,
        title: String,
        description: String = "",
        botUserId: Long? = null,
        avatarShape: String? = null,
        avatarColor: String? = null,
        avatarExpression: String? = null,
        capturedGen: Long = generationFence.currentGeneration,
    ): Deferred<String?> {
        botMaterializationJobs[provisionalId]?.takeIf { it.isActive }?.let { return it }
        val deferred = viewModelScope.async {
            try {
                val payload = JSONObject()
                    .put("username", cleanUsername)
                    .put("firstName", title.ifBlank { cleanUsername })
                    .put("isBot", true)
                    .put("kind", "bot")
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.addContact", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@async null
                val resp = result.getOrElse { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        postBanner("连接机器人 @$cleanUsername 失败：${err.message ?: "网络异常"}")
                    }
                    return@async null
                }
                val resolvedChatId = resp.optLong("chat_id").takeIf { it > 0L }?.toString()
                    ?: resp.optJSONObject("chat")?.optLong("id")?.takeIf { it > 0L }?.toString()
                    ?: return@async null
                materializedBotChatIds[provisionalId] = resolvedChatId
                val resolvedPeerUid = botUserId ?: resp.optLong("user_id").takeIf { it > 0L }
                val nowMs = System.currentTimeMillis()
                _state.update { cur ->
                    val existingReal = cur.chats.firstOrNull { it.id == resolvedChatId }
                    val provChat = cur.chats.firstOrNull { it.id == provisionalId }
                    val preservedDraft = existingReal?.draftText?.takeIf { it.isNotBlank() }
                        ?: provChat?.draftText
                    val migratedChat = (existingReal ?: provChat ?: TelegramChatItem(
                        id = resolvedChatId,
                        title = title,
                        subtitle = "@$cleanUsername",
                        preview = description.trim(),
                        time = nowTimeLabel(nowMs),
                        kind = ConversationKind.DIRECT,
                        isBot = true,
                        username = "@$cleanUsername",
                        lastMessageAtMs = nowMs,
                    )).copy(
                        id = resolvedChatId,
                        title = title.ifBlank { existingReal?.title ?: cleanUsername },
                        isBot = true,
                        username = "@$cleanUsername",
                        avatarShape = avatarShape ?: existingReal?.avatarShape ?: provChat?.avatarShape,
                        avatarColor = avatarColor ?: existingReal?.avatarColor ?: provChat?.avatarColor,
                        avatarExpression = avatarExpression ?: existingReal?.avatarExpression ?: provChat?.avatarExpression,
                        peerUserId = resolvedPeerUid ?: existingReal?.peerUserId ?: provChat?.peerUserId,
                        peerBio = description.trim().ifBlank { existingReal?.peerBio ?: provChat?.peerBio },
                        draftText = preservedDraft ?: "",
                    )
                    val remaining = cur.chats.filterNot { it.id == provisionalId || it.id == resolvedChatId }
                    val nextMsgs = cur.messagesByChat.toMutableMap().apply {
                        val provMsgs = remove(provisionalId)?.map { it.copy(conversationId = resolvedChatId) }.orEmpty()
                        if (provMsgs.isNotEmpty()) {
                            val existingRealMsgs = get(resolvedChatId).orEmpty()
                            val combined = (existingRealMsgs + provMsgs)
                                .distinctBy { it.clientNonce?.let { n -> "n:$n" } ?: it.id }
                                .sortedWith(
                                    compareBy<TelegramMessageItem> { it.timestampMs }
                                        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                                )
                            put(resolvedChatId, combined)
                        }
                    }
                    val nextStarted = if (provisionalId in cur.startedBotChatIds) {
                        (cur.startedBotChatIds - provisionalId) + resolvedChatId
                    } else cur.startedBotChatIds
                    val nextBots = cur.fabushiBots.map { b ->
                        if (matchesBotUsername(b.username, cleanUsername) && b.companionChatId == null) {
                            b.copy(companionChatId = resolvedChatId.toLongOrNull())
                        } else b
                    }
                    cur.copy(
                        chats = sortTelegramChats(listOf(migratedChat) + remaining),
                        messagesByChat = nextMsgs,
                        startedBotChatIds = nextStarted,
                        fabushiBots = nextBots,
                        activeChatId = if (cur.activeChatId == provisionalId) resolvedChatId else cur.activeChatId,
                    )
                }
                resolvedChatId
            } finally {
                botMaterializationJobs.remove(provisionalId)
            }
        }
        botMaterializationJobs[provisionalId] = deferred
        return deferred
    }

    /**
     * Opens a bot chat by `@username` (e.g., `@BotFather` or an official bot with `companionChatId == null`).
     * Immediately opens a provisional chat (<16ms UI response) and idempotently materializes the real
     * server DM via `POST /api/v1/contacts/add` (`is_bot = true`), migrating the chat ID transparently
     * before dispatching any deferred [initialPromptToSend] on the real numeric server chat ID.
     */
    fun openBotByUsername(
        username: String,
        displayName: String = "",
        description: String = "",
        botUserId: Long? = null,
        avatarShape: String? = null,
        avatarColor: String? = null,
        avatarExpression: String? = null,
        initialPromptToSend: String? = null,
    ) {
        val clean = username.trim().trimStart('@')
        if (clean.isBlank()) return
        val cleanPrompt = initialPromptToSend?.trim()?.takeIf { it.isNotEmpty() }
        val existing = _state.value.chats.firstOrNull { ch ->
            (botUserId != null && botUserId > 0L && ch.peerUserId == botUserId) ||
                matchesBotUsername(ch.username, clean)
        }
        if (existing != null && (!existing.id.startsWith("bot:") || !_state.value.isAuthenticated)) {
            openChat(
                chatId = existing.id,
                provisionalTitle = displayName.ifBlank { existing.title },
                provisionalUsername = clean,
                provisionalIsBot = true,
                provisionalAvatarShape = avatarShape ?: existing.avatarShape,
                provisionalAvatarColor = avatarColor ?: existing.avatarColor,
                provisionalPeerUserId = botUserId ?: existing.peerUserId,
                provisionalBio = description.ifBlank { existing.peerBio },
                provisionalAvatarExpression = avatarExpression ?: existing.avatarExpression,
            )
            if (cleanPrompt != null) {
                updateDraft(existing.id, cleanPrompt)
                enqueueOrSendMessage(existing.id, cleanPrompt)
            }
            return
        }

        val provisionalId = "bot:${clean.lowercase(java.util.Locale.ROOT)}"
        val title = displayName.trim().ifBlank { clean }
        openChat(
            chatId = provisionalId,
            provisionalTitle = title,
            provisionalUsername = clean,
            provisionalIsBot = true,
            provisionalAvatarShape = avatarShape,
            provisionalAvatarColor = avatarColor,
            provisionalPeerUserId = botUserId,
            provisionalBio = description.trim().ifBlank { null },
            provisionalAvatarExpression = avatarExpression,
        )
        if (cleanPrompt != null) {
            updateDraft(provisionalId, cleanPrompt)
        }

        if (!_state.value.isAuthenticated) {
            if (cleanPrompt != null) {
                enqueueOrSendMessage(provisionalId, cleanPrompt)
            }
            return
        }
        val capturedGen = generationFence.currentGeneration
        chatsEpoch.incrementAndGet()
        viewModelScope.launch {
            val resolvedChatId = ensureBotMaterializationDeferred(
                provisionalId = provisionalId,
                cleanUsername = clean,
                title = title,
                description = description,
                botUserId = botUserId,
                avatarShape = avatarShape,
                avatarColor = avatarColor,
                avatarExpression = avatarExpression,
                capturedGen = capturedGen,
            ).await() ?: return@launch
            if (!generationFence.isCurrent(capturedGen)) return@launch
            if (cleanPrompt != null) {
                updateDraft(resolvedChatId, cleanPrompt)
                enqueueOrSendMessage(resolvedChatId, cleanPrompt)
            }
            resolvedChatId.toLongOrNull()?.let { numId ->
                fetchServerMessagesForChat(resolvedChatId, numId, markReadAfterLoad = false, trackLoading = true)
                fetchPinnedMessages(resolvedChatId, numId)
                if (cleanPrompt == null) {
                    fetchServerDraft(resolvedChatId)
                }
            }
        }
    }

    /**
     * Desktop-aligned bot pre-start activation (`R5 / AC-6`):
     * Marks the bot chat as started and sends `/start`.
     */
    fun startBotChat(chatId: String) {
        _state.update { it.copy(startedBotChatIds = it.startedBotChatIds + chatId) }
        val active = _state.value.chats.firstOrNull { it.id == chatId }
        if (chatId.startsWith("bot:") && active != null && _state.value.isAuthenticated) {
            val clean = active.username?.trimStart('@').orEmpty().ifBlank { chatId.removePrefix("bot:") }
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val realId = ensureBotMaterializationDeferred(
                    provisionalId = chatId,
                    cleanUsername = clean,
                    title = active.title.ifBlank { clean },
                    description = active.peerBio.orEmpty(),
                    botUserId = active.peerUserId,
                    avatarShape = active.avatarShape,
                    avatarColor = active.avatarColor,
                    avatarExpression = active.avatarExpression,
                    capturedGen = capturedGen,
                ).await()
                if (!generationFence.isCurrent(capturedGen)) return@launch
                if (realId != null) {
                    sendComposerMessage(realId, "/start", silent = false, scheduledAtMs = null, overrideTtlSeconds = null)
                } else {
                    postBanner("启动机器人 @$clean 失败：无法建立服务器会话")
                }
            }
        } else {
            sendComposerMessage(chatId, "/start", silent = false, scheduledAtMs = null, overrideTtlSeconds = null)
        }
    }

    private fun syncFabushiBotsToChats(
        chats: List<TelegramChatItem>,
        bots: List<FabushiBotItem>,
    ): List<TelegramChatItem> {
        if (chats.isEmpty() || bots.isEmpty()) return chats
        return chats.map { ch ->
            val matched = bots.firstOrNull { b ->
                (b.companionChatId != null && ch.id == b.companionChatId.toString()) ||
                    (b.botUserId > 0L && ch.peerUserId == b.botUserId) ||
                    matchesBotUsername(ch.username, b.username)
            }
            if (matched != null) {
                ch.copy(
                    isBot = true,
                    avatarShape = matched.avatarShape.ifBlank { ch.avatarShape },
                    avatarColor = matched.avatarColor.ifBlank { ch.avatarColor },
                    avatarExpression = matched.avatarExpression?.takeIf { it.isNotBlank() } ?: ch.avatarExpression,
                    botExecutionState = matched.executionState.ifBlank { ch.botExecutionState },
                    peerUserId = matched.botUserId.takeIf { it > 0L } ?: ch.peerUserId,
                    peerBio = matched.description.ifBlank { ch.peerBio },
                    username = ch.username ?: matched.username.takeIf { it.isNotBlank() }?.let { "@${it.trimStart('@')}" },
                )
            } else ch
        }
    }

    fun closeChat() {
        val snapshot = _state.value
        val closingChatId = snapshot.activeChatId
        val closingChat = closingChatId?.let { cid -> snapshot.chats.firstOrNull { it.id == cid } }
        val isClosingSecret = closingChat?.isSecretChat == true || closingChat?.kind == ConversationKind.SECRET
        val closingDraft = closingChat?.draftText
        val closingReplyId = snapshot.replyTarget
            ?.takeIf { it.conversationId == closingChatId }
            ?.id
            ?.toLongOrNull()
        _state.update {
            it.copy(
                subScreen = TelegramSubScreen.HOME,
                activeChatId = null,
                activeTopicId = null,
                inChatSearchActive = false,
                inChatSearchQuery = "",
                replyTarget = null,
                editTarget = null,
                composerAttachmentSheetOpen = false,
                streamingRevealOverlayByMessage = emptyMap(),
                activeInlineBotResults = emptyList(),
            )
        }
        if (closingChatId != null && !isClosingSecret && snapshot.isAuthenticated && closingChatId.toLongOrNull() != null) {
            if (!closingDraft.isNullOrBlank()) {
                saveServerDraft(closingChatId, closingDraft, closingReplyId)
            } else {
                clearServerDraft(closingChatId)
            }
        }
    }

    fun openSavedMessages() {
        val existing = _state.value.chats.firstOrNull {
            it.kind == ConversationKind.SAVED_MESSAGES || it.id == "saved-messages"
        }
        if (existing != null) {
            openChat(existing.id)
            return
        }
        if (_state.value.isAuthenticated) {
            createNewGroupOrChannel(ConversationKind.SAVED_MESSAGES, "收藏夹", "")
            return
        }
        val saved = TelegramChatItem(
            id = "saved-messages",
            title = "收藏夹 (Saved Messages)",
            subtitle = "个人笔记与文件箱",
            preview = "",
            time = nowTimeLabel(),
            kind = ConversationKind.SAVED_MESSAGES,
            isPinned = true,
            lastMessageAtMs = System.currentTimeMillis(),
        )
        _state.update { cur ->
            cur.copy(chats = sortTelegramChats(listOf(saved) + cur.chats))
        }
        openChat("saved-messages")
    }

    fun createNewGroupOrChannel(kind: ConversationKind, title: String, description: String, forumEnabled: Boolean = false) {
        val cleanTitle = title.trim().ifBlank { return }
        chatsEpoch.incrementAndGet()
        if (_state.value.isAuthenticated) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val payload = JSONObject()
                    .put("title", cleanTitle)
                    .put("kind", kind.wire)
                    .put("about", description.trim())
                    .put("isForum", forumEnabled && kind == ConversationKind.GROUP)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.createChat", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val chatObj = resp.optJSONObject("chat") ?: resp
                    val serverId = chatObj.optLong("chat_id").takeIf { it > 0L }?.toString()
                        ?: chatObj.optLong("id").takeIf { it > 0L }?.toString()
                    if (serverId == null) {
                        postBanner("创建会话失败：服务器未返回有效会话 ID")
                        return@onSuccess
                    }
                    val parsed = parseServerChatObject(chatObj) ?: TelegramChatItem(
                        id = serverId,
                        title = cleanTitle,
                        subtitle = kind.label,
                        preview = description.trim(),
                        time = nowTimeLabel(),
                        kind = kind,
                        isForum = forumEnabled && kind == ConversationKind.GROUP,
                        lastMessageAtMs = System.currentTimeMillis(),
                    )
                    _state.update { current ->
                        current.copy(
                            chats = sortTelegramChats(listOf(parsed) + current.chats.filterNot { it.id == serverId }),
                            subScreen = TelegramSubScreen.CHAT,
                            activeChatId = serverId,
                            toastBanner = "已创建「${parsed.title}」",
                        )
                    }
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        postBanner("创建会话失败：${err.message ?: "网络异常"}")
                    }
                }
            }
            return
        }

        // Offline local mode fallback (protocol v2 SQLite)
        val id = "${kind.wire}-${UUID.randomUUID().toString().take(8)}"
        val now = System.currentTimeMillis()
        val newChat = TelegramChatItem(
            id = id,
            title = cleanTitle,
            subtitle = kind.label,
            preview = description.trim(),
            time = nowTimeLabel(now),
            kind = kind,
            isForum = forumEnabled && kind == ConversationKind.GROUP,
            lastMessageAtMs = now,
        )
        viewModelScope.launch(Dispatchers.IO) {
            val convJson = JSONObject()
                .put("id", id).put("kind", kind.wire).put("title", cleanTitle)
                .put("description", description.ifBlank { JSONObject.NULL })
                .put("participants", JSONArray().put(JSONObject().put("actorId", actorId).put("role", "owner").put("joinedAtMs", now).put("mutedUntilMs", JSONObject.NULL)))
                .put("ownerId", actorId).put("unreadCount", 0).put("mentionCount", 0)
                .put("pinnedMessageIds", JSONArray()).put("folderIds", JSONArray())
                .put("archived", false).put("pinned", false).put("markedUnread", false)
                .put("createdAtMs", now).put("updatedAtMs", now)
            sendProtocolV2Command(JSONObject().put("type", "createConversation").put("conversation", convJson))
        }
        _state.update { current ->
            current.copy(
                chats = sortTelegramChats(listOf(newChat) + current.chats),
                subScreen = TelegramSubScreen.CHAT,
                activeChatId = id,
            )
        }
    }

    /**
     * ZS-7: Server-backed E2EE prekeys & secret chat initialization (honest fail-closed gate, zero local Alice+Bob simulation).
     */
    fun refreshE2eeStatus() = agentResilienceController.refreshE2eeStatus()

    fun publishE2eePrekeys() = agentResilienceController.publishE2eePrekeys()

    fun createSecretChat(peerName: String) = agentResilienceController.createSecretChat(peerName)

    fun acceptSecretChat(chatId: String) = agentResilienceController.acceptSecretChat(chatId)

    fun rekeySecretChat(chatId: String) = agentResilienceController.rekeySecretChat(chatId)

    fun destroySecretChat(chatId: String) = agentResilienceController.destroySecretChat(chatId)

    fun refreshSecretChat(chatId: String) = agentResilienceController.refreshSecretChat(chatId)

    fun openSecretChatFingerprintDialog(chatId: String?) {
        _state.update { it.copy(secretChatDialogChatId = chatId) }
        if (!chatId.isNullOrBlank() && _state.value.isAuthenticated) {
            agentResilienceController.refreshSecretChat(chatId)
        }
    }

    fun markSecretChatVerified(chatId: String) {
        _state.update { current ->
            current.copy(
                chats = current.chats.map { if (it.id == chatId) it.copy(secretVerified = true) else it },
                secretChatDialogChatId = null,
                toastBanner = "已验证端到端加密会话指纹",
            )
        }
    }

    fun selectForumTopic(topicId: String?) {
        _state.update { it.copy(activeTopicId = topicId) }
    }

    /**
     * Contract #10: telegram.messaging.createTopic expects {conversationId, title, iconEmoji}
     */
    fun createForumTopic(conversationId: String, title: String, emoji: String) {
        val clean = title.trim().ifBlank { return }
        val iconEmoji = emoji.ifBlank { "💡" }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.messaging.createTopic",
                    JSONObject()
                        .put("conversationId", conversationId)
                        .put("title", clean)
                        .put("iconEmoji", iconEmoji),
                )
            }
            result.onSuccess { resp ->
                val topicId = resp.optNonNullString("topicId").ifBlank { "topic-${UUID.randomUUID().toString().take(6)}" }
                val topic = TelegramForumTopic(
                    id = topicId,
                    conversationId = conversationId,
                    title = resp.optNonNullString("title", clean),
                    iconEmoji = resp.optNonNullString("iconEmoji", iconEmoji),
                    lastPreview = "",
                )
                _state.update { current ->
                    val list = current.topicsByChat[conversationId].orEmpty() + topic
                    current.copy(
                        topicsByChat = current.topicsByChat + (conversationId to list),
                        activeTopicId = topic.id,
                    )
                }
            }.onFailure { err ->
                postBanner("创建话题失败：${err.message ?: "未知错误"}")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Rich Messaging, Cloud Drafts, Optimistic Send + Retry, Pins, Reactions & Polls
    // ------------------------------------------------------------------------

    fun updateDraft(conversationId: String, draft: String) {
        val chat = _state.value.chats.firstOrNull { it.id == conversationId }
        val isSecret = chat?.isSecretChat == true || chat?.kind == ConversationKind.SECRET
        if (isSecret && chat.secretChatState.equals("destroyed", ignoreCase = true)) {
            if (draft.isNotEmpty()) postBanner("Secret chat destroyed — messages scrubbed")
            return
        }
        chatDraftEpochFor(conversationId).incrementAndGet()
        _state.update { current ->
            current.copy(
                chats = current.chats.map { if (it.id == conversationId) it.copy(draftText = draft) else it },
            )
        }
        // R3: Never persist cleartext drafts to SQLite/disk or sync them remotely for Secret Chats
        if (!isSecret) {
            agentResilienceController.persistLocalDraft(
                accountId = _state.value.activeAccountId,
                chatId = conversationId,
                text = draft,
                replyToId = _state.value.replyTarget?.id,
            )
        }
    }

    fun saveServerDraft(conversationId: String, text: String, replyToId: Long? = null) {
        val secretBlock = agentResilienceController.isSecretChatCleartextBlocked(conversationId)
        if (secretBlock != null) {
            if (text.isNotBlank()) {
                postBanner("$secretBlock: 加密聊天禁止明文草稿云同步")
            }
            return
        }
        updateDraft(conversationId, text)
        if (text.isBlank()) {
            chatsWithServerDraft.remove(conversationId)
        } else {
            chatsWithServerDraft.add(conversationId)
        }
        val numericId = conversationId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (text.isBlank()) {
                    hostRequestResult("telegram.server.clearDraft", JSONObject().put("chatId", numericId))
                } else {
                    val payload = JSONObject().put("chatId", numericId).put("text", text)
                    replyToId?.let { payload.put("replyToMsgId", it) }
                    hostRequestResult("telegram.server.setDraft", payload)
                }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun clearServerDraft(conversationId: String) {
        updateDraft(conversationId, "")
        chatsWithServerDraft.remove(conversationId)
        if (agentResilienceController.isSecretChatCleartextBlocked(conversationId) != null) return
        val numericId = conversationId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.clearDraft", JSONObject().put("chatId", numericId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun fetchServerDraft(conversationId: String) {
        if (agentResilienceController.isSecretChatCleartextBlocked(conversationId) != null) return
        val numericId = conversationId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedDraftEpoch = chatDraftEpochFor(conversationId).get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.getDraft", JSONObject().put("chatId", numericId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val draftObj = resp.optJSONObject("draft")
                val draftText = draftObj?.optNonNullString("text").orEmpty()
                if (draftText.isNotEmpty()) {
                    chatsWithServerDraft.add(conversationId)
                    _state.update { cur ->
                        if (chatDraftEpochFor(conversationId).get() != capturedDraftEpoch) {
                            return@update cur
                        }
                        cur.copy(
                            chats = cur.chats.map { c ->
                                if (c.id == conversationId && c.draftText.isEmpty()) c.copy(draftText = draftText) else c
                            },
                        )
                    }
                } else {
                    chatsWithServerDraft.remove(conversationId)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun setReplyTarget(message: TelegramMessageItem?) {
        _state.update { it.copy(replyTarget = message, editTarget = null) }
    }

    fun setEditTarget(message: TelegramMessageItem?) {
        if (message != null) {
            val secretBlock = agentResilienceController.isSecretChatCleartextBlocked(message.conversationId)
            if (secretBlock != null) {
                postBanner("$secretBlock: 加密聊天禁止明文编辑消息")
                return
            }
        }
        _state.update { current ->
            val convId = message?.conversationId ?: current.activeChatId
            val updatedChats = if (convId != null && message != null) {
                current.chats.map { if (it.id == convId) it.copy(draftText = message.text) else it }
            } else current.chats
            current.copy(editTarget = message, replyTarget = null, chats = updatedChats)
        }
    }

    fun setInChatSearch(active: Boolean, query: String = "") {
        val convId = _state.value.activeChatId
        agentResilienceController.setInChatSearch(active, query)
        if (active && query.isNotBlank() && convId != null) {
            if (_state.value.isAuthenticated && convId.toLongOrNull() != null) {
                searchServerMessages(query, chatId = convId)
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    hostRequestResult("telegram.messaging.searchMessages", JSONObject().put("conversationId", convId).put("query", query))
                }
            }
        }
    }

    fun nextInChatSearchMatch() = agentResilienceController.nextInChatSearchMatch()

    fun prevInChatSearchMatch() = agentResilienceController.prevInChatSearchMatch()

    private fun formatE2eeOrNetworkError(prefix: String, err: Throwable?): String {
        val msg = err?.message.orEmpty()
        return if (msg.contains("e2ee_plaintext_forbidden", ignoreCase = true) ||
            (msg.contains("403") && msg.contains("plaintext", ignoreCase = true))
        ) {
            "403 e2ee_plaintext_forbidden: 加密聊天拒绝明文操作"
        } else {
            "$prefix：${msg.ifBlank { "网络异常" }}"
        }
    }

    fun sendComposerMessage(
        conversationId: String,
        rawText: String,
        silent: Boolean = false,
        scheduledAtMs: Long? = null,
        overrideTtlSeconds: Int? = null,
    ) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        val resolvedConvId = if (conversationId.startsWith("bot:")) {
            materializedBotChatIds[conversationId] ?: conversationId
        } else conversationId
        if (resolvedConvId != conversationId) {
            sendComposerMessage(resolvedConvId, rawText, silent, scheduledAtMs, overrideTtlSeconds)
            return
        }

        // R3: Fail-closed Secret Chat lockdown (destroyed tombstone, scheduled block, and edit block)
        val currentChatCheck = _state.value.chats.firstOrNull { it.id == conversationId }
        val isSecretChat = currentChatCheck?.isSecretChat == true || currentChatCheck?.kind == ConversationKind.SECRET
        if (isSecretChat) {
            if (currentChatCheck.secretChatState.equals("destroyed", ignoreCase = true)) {
                postBanner("Secret chat destroyed — messages scrubbed")
                return
            }
            if (scheduledAtMs != null) {
                postBanner("E2EE_PLAINTEXT_FORBIDDEN: 加密聊天禁止明文定时发送")
                return
            }
            if (_state.value.editTarget?.conversationId == conversationId) {
                _state.update { it.copy(editTarget = null) }
                postBanner("E2EE_PLAINTEXT_FORBIDDEN: 加密聊天禁止明文编辑消息")
                return
            }
        }

        // If Mika is waiting for an `ask_user` input on this thread, answer it directly!
        val bridge = mikaBridge
        if (bridge != null && bridge.answerAsk(trimmed, conversationId, null)) {
            updateDraft(conversationId, "")
            return
        }

        // Editing branch -> real server PUT /api/v1/chats/{id}/messages/{mid} with rollback on failure
        val editing = _state.value.editTarget
        if (editing != null && editing.conversationId == conversationId) {
            chatMessagesEpochFor(conversationId).incrementAndGet()
            val (plain, entities) = TelegramEntitiesEngine.parseMarkdownAndAutoEntities(trimmed)
            val prevMsg = editing
            updateMessageInChat(conversationId, editing.id) {
                it.copy(text = plain, rawMarkdownText = trimmed, entities = entities, edited = true)
            }
            _state.update { current ->
                current.copy(
                    editTarget = null,
                    chats = current.chats.map { if (it.id == conversationId) it.copy(draftText = "") else it },
                )
            }
            val numericChatId = conversationId.toLongOrNull()
            val numericMsgId = editing.id.toLongOrNull()
            if (_state.value.isAuthenticated && numericChatId != null && numericMsgId != null) {
                val capturedGen = generationFence.currentGeneration
                viewModelScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        hostRequestResult(
                            "telegram.server.editMessage",
                            JSONObject()
                                .put("chatId", numericChatId)
                                .put("messageId", numericMsgId)
                                .put("text", plain)
                                .put("entities", serializeEntities(entities)),
                        )
                    }
                    if (!generationFence.isCurrent(capturedGen)) return@launch
                    result.onFailure { err ->
                        if (isUnauthorizedError(err)) {
                            handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                        } else {
                            updateMessageInChat(conversationId, editing.id) { prevMsg }
                            postBanner(formatE2eeOrNetworkError("编辑消息失败", err))
                        }
                    }
                }
            } else {
                viewModelScope.launch(Dispatchers.IO) {
                    sendProtocolV2Command(
                        JSONObject()
                            .put("type", "editMessage")
                            .put("conversationId", conversationId)
                            .put("messageId", editing.id)
                            .put("content", JSONObject().put("type", "text").put("data", JSONObject().put("text", JSONObject().put("text", plain).put("entities", serializeEntities(entities))))),
                    )
                }
            }
            return
        }

        val currentChat = _state.value.chats.firstOrNull { it.id == conversationId }
        val hadDraft = currentChat?.draftText?.isNotBlank() == true || conversationId in chatsWithServerDraft
        val (plainText, entities) = TelegramEntitiesEngine.parseMarkdownAndAutoEntities(trimmed)
        val reply = _state.value.replyTarget?.takeIf { it.conversationId == conversationId }
        val replyHeader = reply?.let {
            TelegramReplyHeader(
                replyToMessageId = it.id,
                senderName = it.senderName,
                quoteText = it.text.take(96),
            )
        }
        val effectiveTtl = overrideTtlSeconds ?: currentChat?.ttlSeconds?.takeIf { it > 0 }
        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val msgId = "msg-${clientNonce.takeLast(10)}"
        val isChannel = currentChat?.kind == ConversationKind.CHANNEL

        // K-F22: Optimistic outgoing message ALWAYS starts as "sending" (NEVER "read"!)
        val newMsg = TelegramMessageItem(
            id = msgId,
            conversationId = conversationId,
            senderId = currentServerUserId?.toString() ?: actorId,
            senderName = _state.value.activeAccount?.displayName ?: "我",
            text = plainText,
            rawMarkdownText = trimmed,
            entities = entities,
            contentType = "text",
            outgoing = true,
            time = if (scheduledAtMs != null) "🕒 定时 ${nowTimeLabel(scheduledAtMs)}" else nowTimeLabel(nowMs),
            timestampMs = nowMs,
            deliveryState = "sending",
            silent = silent,
            scheduledAtMs = scheduledAtMs,
            ttlSeconds = effectiveTtl,
            topicId = _state.value.activeTopicId,
            replyHeader = replyHeader,
            viewsCount = if (isChannel) 1 else null,
            commentsCount = if (isChannel) 0 else null,
            clientNonce = clientNonce,
        )

        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        appendMessageToChat(conversationId, newMsg, clearDraft = true)
        if (_state.value.isAuthenticated && conversationId.toLongOrNull() != null && hadDraft) {
            clearServerDraft(conversationId)
        }
        dispatchOutgoingMessage(conversationId, currentChat, newMsg)
        handleSlashNavigationAndLocalCommands(conversationId, plainText)
    }

    fun retryFailedMessage(conversationId: String, messageId: String) {
        val msg = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId } ?: return
        if (msg.deliveryState != "failed") return
        chatMessagesEpochFor(conversationId).incrementAndGet()
        val currentChat = _state.value.chats.firstOrNull { it.id == conversationId }
        val validNonce = msg.clientNonce?.takeIf { it.toLongOrNull()?.let { n -> n > 0L } == true }
            ?: nextClientNonce()
        val retrying = msg.copy(
            deliveryState = "sending",
            clientNonce = validNonce,
        )
        updateMessageInChat(conversationId, messageId) { retrying }
        updateChatLastDeliveryState(conversationId, "sending")
        dispatchOutgoingMessage(conversationId, currentChat, retrying)
    }

    private fun dispatchOutgoingMessage(
        conversationId: String,
        currentChat: TelegramChatItem?,
        msg: TelegramMessageItem,
    ) {
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            var effectiveConvId = conversationId
            var numericChatId = effectiveConvId.toLongOrNull()
            // R3 (BC-4): If sending into provisional `bot:<username>` while authenticated, materialize real chat first!
            if (_state.value.isAuthenticated && numericChatId == null && effectiveConvId.startsWith("bot:") && currentChat?.isSecretChat != true) {
                val cleanHandle = currentChat?.username?.trimStart('@').orEmpty()
                    .ifBlank { effectiveConvId.removePrefix("bot:") }
                val materializedId = ensureBotMaterializationDeferred(
                    provisionalId = effectiveConvId,
                    cleanUsername = cleanHandle,
                    title = currentChat?.title?.ifBlank { cleanHandle } ?: cleanHandle,
                    description = currentChat?.peerBio.orEmpty(),
                    botUserId = currentChat?.peerUserId,
                    avatarShape = currentChat?.avatarShape,
                    avatarColor = currentChat?.avatarColor,
                    avatarExpression = currentChat?.avatarExpression,
                    capturedGen = capturedGen,
                ).await()
                if (!generationFence.isCurrent(capturedGen)) return@launch
                if (materializedId == null || materializedId.toLongOrNull() == null) {
                    updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "failed") }
                    updateChatLastDeliveryState(effectiveConvId, "failed")
                    postBanner("发送失败：无法建立机器人 @$cleanHandle 会话")
                    return@launch
                }
                effectiveConvId = materializedId
                numericChatId = materializedId.toLong()
            }

            if (_state.value.isAuthenticated && numericChatId != null && currentChat?.isSecretChat != true) {
                val payload = JSONObject()
                    .put("chatId", numericChatId)
                    .put("text", msg.text)
                    .put("entities", serializeEntities(msg.entities))
                    .put("silent", msg.silent)
                msg.clientNonce?.let { payload.put("clientNonce", it) }
                msg.replyHeader?.replyToMessageId?.toLongOrNull()?.let { payload.put("replyTo", it) }
                msg.topicId?.toLongOrNull()?.let { payload.put("topicId", it) }
                msg.scheduledAtMs?.let { payload.put("scheduledAtMs", it) }

                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.sendMessage", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val serverMsgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: resp.optLong("id").takeIf { it > 0L }?.toString()
                        ?: msg.id
                    val serverDateMs = resp.optLong("date_ms").takeIf { it > 0L } ?: msg.timestampMs
                    val pts = resp.optLong("pts", 0L)
                    if (pts > 0L) chatPtsMap[numericChatId] = maxOf(chatPtsMap[numericChatId] ?: 0L, pts)
                    _state.update { cur ->
                        val existingList = cur.messagesByChat[effectiveConvId].orEmpty()
                        val alreadyHasServerId = serverMsgId != msg.id && existingList.any { it.id == serverMsgId }
                        val hasLocal = existingList.any { it.id == msg.id }
                        val updatedList = when {
                            alreadyHasServerId -> {
                                existingList.filterNot { it.id == msg.id }.map { existing ->
                                    if (existing.id == serverMsgId) {
                                        existing.copy(
                                            deliveryState = if (existing.deliveryState == "read") "read" else "sent",
                                            timestampMs = serverDateMs,
                                        )
                                    } else existing
                                }
                            }
                            hasLocal -> {
                                existingList.map { existing ->
                                    if (existing.id == msg.id) {
                                        existing.copy(
                                            id = serverMsgId,
                                            conversationId = effectiveConvId,
                                            deliveryState = if (existing.deliveryState == "read") "read" else "sent",
                                            timestampMs = serverDateMs,
                                            time = nowTimeLabel(serverDateMs),
                                        )
                                    } else existing
                                }
                            }
                            else -> {
                                val materializedMsg = msg.copy(
                                    id = serverMsgId,
                                    conversationId = effectiveConvId,
                                    deliveryState = "sent",
                                    timestampMs = serverDateMs,
                                    time = nowTimeLabel(serverDateMs),
                                )
                                (existingList + materializedMsg).sortedWith(
                                    compareBy<TelegramMessageItem> { it.timestampMs }
                                        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                                )
                            }
                        }
                        val nextMessagesByChat = cur.messagesByChat.toMutableMap().apply {
                            if (effectiveConvId != conversationId) {
                                val remainingProv = get(conversationId).orEmpty().filterNot { it.id == msg.id }
                                if (remainingProv.isEmpty()) remove(conversationId) else put(conversationId, remainingProv)
                            }
                            put(effectiveConvId, updatedList)
                        }
                        val updatedChats = cur.chats.map { c ->
                            if (c.id == effectiveConvId) {
                                c.copy(
                                    lastDeliveryState = if (c.lastDeliveryState == "read") "read" else "sent",
                                    lastMessageAtMs = maxOf(c.lastMessageAtMs, serverDateMs),
                                    time = nowTimeLabel(maxOf(c.lastMessageAtMs, serverDateMs)),
                                )
                            } else c
                        }
                        cur.copy(
                            messagesByChat = nextMessagesByChat,
                            chats = sortTelegramChats(updatedChats),
                        )
                    }
                    serverMsgId.toLongOrNull()?.let { srvNum ->
                        cacheMessageJsonAsync(
                            numericChatId,
                            JSONObject()
                                .put("id", srvNum)
                                .put("chat_id", numericChatId)
                                .put("sender_id", currentServerUserId ?: 0L)
                                .put("sender_name", msg.senderName)
                                .put("text", msg.text)
                                .put("date_ms", serverDateMs)
                                .put("is_outgoing", true)
                                .apply {
                                    msg.clientNonce?.toLongOrNull()?.let { put("client_nonce", it) }
                                },
                            capturedGen,
                        )
                    }
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "failed") }
                        updateChatLastDeliveryState(effectiveConvId, "failed")
                        postBanner(formatE2eeOrNetworkError("发送失败", err))
                    }
                }
            } else if (currentChat?.isSecretChat == true) {
                // Contract #11: telegram.e2ee.sendEncrypted expects {chatId, plaintext, mode}
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.e2ee.sendEncrypted",
                        JSONObject()
                            .put("chatId", effectiveConvId)
                            .put("plaintext", msg.text)
                            .put("mode", "secret_chat"),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "sent") }
                    updateChatLastDeliveryState(effectiveConvId, "sent")
                }.onFailure { err ->
                    updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "failed") }
                    updateChatLastDeliveryState(effectiveConvId, "failed")
                    postBanner(formatE2eeOrNetworkError("端到端加密发送失败", err))
                }
            } else {
                val result = withContext(Dispatchers.IO) {
                    sendProtocolV2Command(
                        JSONObject()
                            .put("type", "sendMessage")
                            .put("conversationId", effectiveConvId)
                            .put("clientMessageId", msg.id)
                            .put(
                                "content",
                                JSONObject().put("type", "text").put(
                                    "data",
                                    JSONObject().put("text", JSONObject().put("text", msg.text).put("entities", serializeEntities(msg.entities))),
                                ),
                            )
                            .put("replyToMessageId", msg.replyHeader?.replyToMessageId ?: JSONObject.NULL)
                            .put("threadRootMessageId", msg.topicId ?: JSONObject.NULL)
                            .put("scheduledAtMs", msg.scheduledAtMs ?: JSONObject.NULL)
                            .put("silent", msg.silent)
                            .put("protectedContent", false),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "sent") }
                    updateChatLastDeliveryState(effectiveConvId, "sent")
                }.onFailure { err ->
                    updateMessageInChat(effectiveConvId, msg.id) { it.copy(deliveryState = "failed") }
                    updateChatLastDeliveryState(effectiveConvId, "failed")
                    postBanner("本地发送失败：${err.message ?: "未知错误"}")
                }
            }
        }
    }

    private fun cacheMessageJsonAsync(
        chatIdNum: Long,
        msgJson: JSONObject,
        expectedGen: Long = generationFence.currentGeneration,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!generationFence.isCurrent(expectedGen)) return@launch
            runCatching {
                hostRequestResult(
                    "telegram.server.cacheMessages",
                    JSONObject()
                        .put("chatId", chatIdNum)
                        .put("messages", JSONArray().put(msgJson))
                        .put("replace", false),
                )
            }
        }
    }

    private fun recordDeleteTombstone(chatId: String, messageId: String) {
        deletedMessageTombstones
            .computeIfAbsent(chatId) { ConcurrentHashMap() }[messageId] = System.currentTimeMillis()
    }

    private fun clearDeleteTombstone(chatId: String, messageId: String) {
        deletedMessageTombstones[chatId]?.remove(messageId)
    }

    private fun filterActiveDeleteTombstones(chatId: String, items: List<TelegramMessageItem>): List<TelegramMessageItem> {
        val map = deletedMessageTombstones[chatId] ?: return items
        if (map.isEmpty()) return items
        val now = System.currentTimeMillis()
        map.entries.removeIf { (_, ts) -> now - ts > DELETE_TOMBSTONE_TTL_MS }
        if (map.isEmpty()) return items
        return items.filterNot { map.containsKey(it.id) }
    }

    private fun updateChatLastDeliveryState(conversationId: String, deliveryState: String) {
        _state.update { cur ->
            cur.copy(
                chats = cur.chats.map { c ->
                    if (c.id == conversationId) c.copy(lastDeliveryState = deliveryState) else c
                },
            )
        }
    }

    private fun handleSlashNavigationAndLocalCommands(conversationId: String, plainText: String) {
        when {
            plainText.startsWith("/wallet") -> navigateTo(TelegramSubScreen.TON_WALLET)
            plainText.startsWith("/dharma") -> navigateTo(TelegramSubScreen.GLOBAL_DHARMA)
            plainText.startsWith("/newbot") -> navigateTo(TelegramSubScreen.BOTFATHER)
            plainText.startsWith("/mika") -> {
                val taskPrompt = plainText.removePrefix("/mika").trim()
                if (taskPrompt.isNotBlank()) {
                    runWithMikaFromChat(conversationId, taskPrompt)
                } else {
                    navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
                }
            }
        }
    }

    /**
     * Contract #18: mika.registerTaskEvent expects {taskId, stepIndex, phase, summary}.
     * Zero dead "bot-mika-phone" IDs and zero fake delay(450) "ready" fallback when mikaBridge == null.
     */
    fun runWithMikaFromChat(conversationId: String, taskPrompt: String) {
        val cleanPrompt = taskPrompt.trim().ifBlank { return }
        val taskId = "mika-task-${UUID.randomUUID().toString().take(8)}"
        val cardId = "msg-$taskId"
        val bridge = mikaBridge

        if (bridge == null) {
            val unavailableCard = TelegramMessageItem(
                id = cardId,
                conversationId = conversationId,
                senderId = "mika-local-agent",
                senderName = "Mika 手机操控智能体",
                text = "Mika 本机操控服务当前不可用，请确认在完整的 Fabushi Android 运行环境中开启相关权限。",
                contentType = "mikaTask",
                outgoing = false,
                time = nowTimeLabel(),
                deliveryState = "failed",
                mikaTaskId = taskId,
                mikaTaskStatus = "unavailable",
                mikaStepLogs = listOf("Mika HostChannel 未连接"),
            )
            appendMessageToChat(conversationId, unavailableCard, clearDraft = false)
            postBanner("Mika 手机操控桥接不可用")
            return
        }

        val taskCard = TelegramMessageItem(
            id = cardId,
            conversationId = conversationId,
            senderId = "mika-local-agent",
            senderName = "Mika 手机操控智能体",
            text = "🤖 已受理本机操控任务：「$cleanPrompt」",
            contentType = "mikaTask",
            outgoing = false,
            time = nowTimeLabel(),
            deliveryState = "sent",
            mikaTaskId = taskId,
            mikaTaskStatus = "running",
            mikaStepLogs = listOf("已投递至 Mika HostChannel"),
            inlineKeyboard = listOf(
                InlineKeyboardRow(
                    listOf(
                        InlineKeyboardButtonModel("open-mika", "📱 打开 Mika 操控中心", InlineKeyboardButtonKind.MIKA_ACTION, "open_workspace"),
                        InlineKeyboardButtonModel("stop-mika", "⏹ 紧急停止", InlineKeyboardButtonKind.MIKA_ACTION, "stop_task"),
                    ),
                ),
            ),
        )
        appendMessageToChat(conversationId, taskCard, clearDraft = false)

        viewModelScope.launch(Dispatchers.IO) {
            hostRequestResult(
                "mika.registerTaskEvent",
                JSONObject()
                    .put("taskId", taskId)
                    .put("stepIndex", mikaStepCounter.incrementAndGet())
                    .put("phase", "started")
                    .put("summary", cleanPrompt),
            )
        }

        val startTs = System.currentTimeMillis()
        mikaRunStepTimestamps[conversationId] = mutableListOf("已投递至 Mika HostChannel" to startTs)
        syncMikaUnifiedOpenBotState(
            threadId = conversationId,
            title = cleanPrompt.take(48),
            detail = "已投递至 Mika HostChannel",
            status = "running",
            isCompleted = false,
        )

        bridge.submitPhoneTask(cleanPrompt, conversationId) { stepUpdate ->
            val stepTs = System.currentTimeMillis()
            recordMikaStepTimestampIfDistinct(conversationId, stepUpdate, stepTs)
            val nextStatus = classifyMikaStepStatus(stepUpdate)
            val updatedTrace = buildMikaRealTimestampTrace(cardId, conversationId)
            updateMessageInChat(conversationId, cardId) { existing ->
                existing.copy(
                    mikaStepLogs = (existing.mikaStepLogs + stepUpdate).takeLast(12),
                    mikaTaskStatus = nextStatus,
                    turnTrace = updatedTrace ?: existing.turnTrace,
                )
            }
            if (updatedTrace != null) {
                agentResilienceController.recordTurnTrace(cardId, updatedTrace)
            }
            syncMikaUnifiedOpenBotState(
                threadId = conversationId,
                title = cleanPrompt.take(48),
                detail = stepUpdate,
                status = nextStatus,
                isCompleted = nextStatus == "completed",
            )
        }
        refreshMikaSnapshot()
    }

    fun resolveMikaConfirmation(approved: Boolean, threadId: String? = null, askId: String? = null) {
        val bridge = mikaBridge
        if (bridge == null) {
            postBanner("Mika 手机操控桥接不可用")
            return
        }
        val targetThread = threadId?.trim()?.takeIf { it.isNotEmpty() }
            ?: _state.value.mikaSnapshot.pendingAskThreadId?.trim()?.takeIf { it.isNotEmpty() }
        bridge.resolveConfirmation(approved, threadId, askId)
        if (approved) {
            _state.update { cur ->
                val updatedTasks = cur.backgroundTasks.map { task ->
                    val matches = (targetThread != null && (task.id == "mika-$targetThread" || (task.kind == BackgroundTaskKind.MIKA_PHONE && task.chatId == targetThread))) ||
                        (targetThread == null && task.kind == BackgroundTaskKind.MIKA_PHONE)
                    if (matches && (task.status == BackgroundTaskStatus.WAITING || task.status == BackgroundTaskStatus.ANOMALY_DETECTED)) {
                        task.copy(status = BackgroundTaskStatus.RUNNING)
                    } else task
                }
                cur.copy(backgroundTasks = updatedTasks)
            }
        } else {
            clearMikaUnifiedTask(targetThread)
        }
        refreshMikaSnapshot()
        billingCommunityController.refreshOrcaInbox()
        postBanner(if (approved) "已批准 Mika 操作确认" else "已拒绝 Mika 操作请求")
    }

    fun answerMikaInput(text: String, threadId: String? = null, askId: String? = null): Boolean {
        val bridge = mikaBridge ?: return false
        val targetThread = threadId?.trim()?.takeIf { it.isNotEmpty() }
            ?: _state.value.mikaSnapshot.pendingAskThreadId?.trim()?.takeIf { it.isNotEmpty() }
        val ok = bridge.answerAsk(text, threadId, askId)
        if (ok) {
            _state.update { cur ->
                val updatedTasks = cur.backgroundTasks.map { task ->
                    val matches = (targetThread != null && (task.id == "mika-$targetThread" || (task.kind == BackgroundTaskKind.MIKA_PHONE && task.chatId == targetThread))) ||
                        (targetThread == null && task.kind == BackgroundTaskKind.MIKA_PHONE)
                    if (matches && (task.status == BackgroundTaskStatus.WAITING || task.status == BackgroundTaskStatus.ANOMALY_DETECTED)) {
                        task.copy(status = BackgroundTaskStatus.RUNNING)
                    } else task
                }
                cur.copy(backgroundTasks = updatedTasks)
            }
            refreshMikaSnapshot()
            billingCommunityController.refreshOrcaInbox()
        }
        return ok
    }

    fun toggleReaction(conversationId: String, messageId: String, emoji: String) {
        val reactionKey = "$conversationId:$messageId"
        val prevMsg = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId } ?: return
        val prevReactions = prevMsg.reactions
        chatMessagesEpochFor(conversationId).incrementAndGet()

        val token = inFlightMutationSeq.incrementAndGet()
        inFlightReactions[reactionKey] = token
        updateMessageInChat(conversationId, messageId) { msg ->
            val existing = msg.reactions.firstOrNull { it.reaction == emoji }
            val updated = when {
                existing == null -> msg.reactions + ChatReaction(emoji, 1, true)
                existing.chosenByMe && existing.count <= 1 -> msg.reactions.filterNot { it.reaction == emoji }
                existing.chosenByMe -> msg.reactions.map { if (it.reaction == emoji) it.copy(count = it.count - 1, chosenByMe = false) else it }
                else -> msg.reactions.map { if (it.reaction == emoji) it.copy(count = it.count + 1, chosenByMe = true) else it }
            }
            msg.copy(reactions = updated)
        }

        val numericChatId = conversationId.toLongOrNull()
        val numericMsgId = messageId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null && numericMsgId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.sendReaction",
                        JSONObject()
                            .put("chatId", numericChatId)
                            .put("messageId", numericMsgId)
                            .put("emoji", emoji)
                            .put("action", "toggle"),
                    )
                }
                if (result.isFailure && isUnauthorizedError(result.exceptionOrNull())) {
                    inFlightReactions.remove(reactionKey, token)
                    handleUnauthorizedSession(result.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
                if (!inFlightReactions.remove(reactionKey, token)) return@launch
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val arr = resp.optJSONArray("reactions")
                    if (arr != null) {
                        val authoritative = parseReactionsArray(arr)
                        updateMessageInChat(conversationId, messageId) { it.copy(reactions = authoritative) }
                    }
                }.onFailure { err ->
                    updateMessageInChat(conversationId, messageId) { it.copy(reactions = prevReactions) }
                    postBanner("表情回应失败：${err.message ?: "网络异常"}")
                }
            }
        } else {
            inFlightReactions.remove(reactionKey, token)
        }
    }

    fun fetchPinnedMessages(chatId: String, numericId: Long) {
        val capturedGen = generationFence.currentGeneration
        val capturedPinsEpoch = chatPinsEpochFor(chatId).get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listPinnedMessages", JSONObject().put("chatId", numericId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                if (inFlightMessagePins.containsKey(chatId) || chatPinsEpochFor(chatId).get() != capturedPinsEpoch) {
                    return@onSuccess
                }
                val pinIds = parsePinnedMessageIds(resp)
                applyPinnedMessageIdsToChat(chatId, pinIds)
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun togglePinMessage(conversationId: String, messageId: String) {
        chatPinsEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        val curState = _state.value
        val chat = curState.chats.firstOrNull { it.id == conversationId }
        val msgs = curState.messagesByChat[conversationId].orEmpty()
        val target = msgs.firstOrNull { it.id == messageId }
        val prevPins = chat?.pinnedMessageIds.orEmpty()
        val isCurrentlyPinned = target?.pinned == true || messageId in prevPins
        val nextPinned = !isCurrentlyPinned
        val optimisticPins = if (nextPinned) (prevPins + messageId).distinct() else prevPins.filterNot { it == messageId }

        val numericChatId = conversationId.toLongOrNull()
        val numericMsgId = messageId.toLongOrNull()
        if (curState.isAuthenticated && numericChatId != null && numericMsgId != null) {
            val entry = inFlightMutationSeq.incrementAndGet() to optimisticPins.toSet()
            inFlightMessagePins[conversationId] = entry
            applyPinnedMessageIdsToChat(conversationId, optimisticPins)
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val method = if (nextPinned) "telegram.server.pinMessage" else "telegram.server.unpinMessage"
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        method,
                        JSONObject().put("chatId", numericChatId).put("messageId", numericMsgId),
                    )
                }
                if (result.isFailure && isUnauthorizedError(result.exceptionOrNull())) {
                    inFlightMessagePins.remove(conversationId, entry)
                    handleUnauthorizedSession(result.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
                if (!inFlightMessagePins.remove(conversationId, entry)) return@launch
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val serverPins = parsePinnedMessageIds(resp)
                    applyPinnedMessageIdsToChat(conversationId, serverPins)
                    postBanner(if (nextPinned) "消息已置顶" else "已取消置顶")
                }.onFailure { err ->
                    applyPinnedMessageIdsToChat(conversationId, prevPins)
                    postBanner("置顶消息失败：${err.message ?: "无权限或网络异常"}")
                }
            }
        } else {
            applyPinnedMessageIdsToChat(conversationId, optimisticPins)
            postBanner(if (nextPinned) "消息已置顶" else "已取消置顶")
        }
    }

    private fun applyPinnedMessageIdsToChat(chatId: String, pinnedIds: List<String>) {
        val pinSet = pinnedIds.toSet()
        _state.update { current ->
            val updatedMsgs = current.messagesByChat[chatId]?.map { m ->
                m.copy(pinned = m.id in pinSet)
            }
            val updatedChats = current.chats.map { c ->
                if (c.id == chatId) c.copy(pinnedMessageIds = pinnedIds) else c
            }
            current.copy(
                chats = updatedChats,
                messagesByChat = if (updatedMsgs != null) current.messagesByChat + (chatId to updatedMsgs) else current.messagesByChat,
            )
        }
    }

    fun cyclePinnedBanner(conversationId: String): String? {
        val chat = _state.value.chats.firstOrNull { it.id == conversationId } ?: return null
        val pins = chat.pinnedMessageIds
        if (pins.isEmpty()) return null
        val currentIdx = _state.value.pinnedBannerIndexByChat[conversationId] ?: 0
        val nextIdx = (currentIdx + 1) % pins.size
        _state.update { it.copy(pinnedBannerIndexByChat = it.pinnedBannerIndexByChat + (conversationId to nextIdx)) }
        return pins[nextIdx]
    }

    fun deleteMessage(conversationId: String, messageId: String, forEveryone: Boolean) {
        recordDeleteTombstone(conversationId, messageId)
        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatPinsEpochFor(conversationId).incrementAndGet()
        var removedMessage: TelegramMessageItem? = null
        var wasPinned = false
        _state.update { current ->
            val currentMsgs = current.messagesByChat[conversationId].orEmpty()
            removedMessage = currentMsgs.firstOrNull { it.id == messageId }
            wasPinned = current.chats.firstOrNull { it.id == conversationId }?.pinnedMessageIds?.contains(messageId) == true
            val updated = currentMsgs.filterNot { it.id == messageId }
            val updatedChats = current.chats.map { c ->
                if (c.id == conversationId) c.copy(pinnedMessageIds = c.pinnedMessageIds.filterNot { it == messageId }) else c
            }
            current.copy(
                messagesByChat = current.messagesByChat + (conversationId to updated),
                chats = updatedChats,
                inChatSearchState = refreshInChatSearchForMessages(current, conversationId, updated),
            )
        }
        val numericChatId = conversationId.toLongOrNull()
        val numericMsgId = messageId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null && numericMsgId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.deleteMessage",
                        JSONObject()
                            .put("chatId", numericChatId)
                            .put("messageId", numericMsgId)
                            .put("revoke", forEveryone),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    postBanner(if (forEveryone) "已为双方撤回消息" else "已删除消息")
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        clearDeleteTombstone(conversationId, messageId)
                        val restoreMsg = removedMessage
                        val restorePin = wasPinned
                        _state.update { current ->
                            val existingMsgs = current.messagesByChat[conversationId].orEmpty()
                            val restoredMsgs = if (restoreMsg != null && existingMsgs.none { it.id == restoreMsg.id }) {
                                (existingMsgs + restoreMsg).sortedWith(
                                    compareBy<TelegramMessageItem> { it.timestampMs }
                                        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                                )
                            } else {
                                existingMsgs
                            }
                            val restoredChats = if (restorePin) {
                                current.chats.map { c ->
                                    if (c.id == conversationId && messageId !in c.pinnedMessageIds) {
                                        c.copy(pinnedMessageIds = c.pinnedMessageIds + messageId)
                                    } else c
                                }
                            } else {
                                current.chats
                            }
                            current.copy(
                                messagesByChat = current.messagesByChat + (conversationId to restoredMsgs),
                                chats = restoredChats,
                                toastBanner = "删除消息失败：${err.message ?: "网络异常"}",
                            )
                        }
                    }
                }
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                sendProtocolV2Command(
                    JSONObject()
                        .put("type", "deleteMessages")
                        .put("conversationId", conversationId)
                        .put("messageIds", JSONArray().put(messageId))
                        .put("forEveryone", forEveryone),
                )
            }
            postBanner(if (forEveryone) "已撤回消息" else "已删除消息")
        }
    }

    fun forwardMessage(sourceMessage: TelegramMessageItem, targetConversationId: String) {
        val sourceChat = _state.value.chats.firstOrNull { it.id == sourceMessage.conversationId }
        val targetChat = _state.value.chats.firstOrNull { it.id == targetConversationId } ?: return
        if (sourceChat?.isSecretChat == true || sourceChat?.kind == ConversationKind.SECRET || sourceChat?.noForwards == true) {
            postBanner("NO_FORWARDS_PROTECTED: 受保护会话或加密聊天禁止转发消息")
            return
        }
        if (targetChat.isSecretChat || targetChat.kind == ConversationKind.SECRET) {
            postBanner("E2EE_PLAINTEXT_FORBIDDEN: 禁止向加密聊天明文转发消息")
            return
        }
        chatMessagesEpochFor(targetConversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val forwarded = sourceMessage.copy(
            id = "msg-fwd-${clientNonce.takeLast(8)}",
            conversationId = targetConversationId,
            outgoing = true,
            time = nowTimeLabel(nowMs),
            timestampMs = nowMs,
            deliveryState = "sending",
            forwardHeader = TelegramForwardHeader(originName = sourceMessage.senderName, dateLabel = sourceMessage.time),
            pinned = false,
            reactions = emptyList(),
            clientNonce = clientNonce,
        )
        appendMessageToChat(targetConversationId, forwarded, clearDraft = false)
        val targetNumId = targetConversationId.toLongOrNull()
        val srcChatNumId = sourceMessage.conversationId.toLongOrNull()
        val srcMsgNumId = sourceMessage.id.toLongOrNull()
        if (_state.value.isAuthenticated && targetNumId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val payload = JSONObject()
                    .put("chatId", targetNumId)
                    .put("text", sourceMessage.text)
                    .put("clientNonce", clientNonce)
                if (srcChatNumId != null && srcMsgNumId != null) {
                    payload.put("forwardFromChatId", srcChatNumId).put("forwardFromMsgId", srcMsgNumId)
                }
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.sendMessage", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val srvId = resp.optLong("message_id").takeIf { it > 0L }?.toString() ?: forwarded.id
                    updateMessageInChat(targetConversationId, forwarded.id) { it.copy(id = srvId, deliveryState = "sent") }
                    postBanner("已转发至「${targetChat.title}」")
                }.onFailure { err ->
                    updateMessageInChat(targetConversationId, forwarded.id) { it.copy(deliveryState = "failed") }
                    postBanner(formatE2eeOrNetworkError("转发失败", err))
                }
            }
        } else {
            updateMessageInChat(targetConversationId, forwarded.id) { it.copy(deliveryState = "sent") }
            postBanner("已转发至「${targetChat.title}」")
        }
    }

    fun forwardMessagesBatch(fromChatId: String, toChatId: String, messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        val sourceChat = _state.value.chats.firstOrNull { it.id == fromChatId }
        val targetChat = _state.value.chats.firstOrNull { it.id == toChatId }
        if (sourceChat?.isSecretChat == true || sourceChat?.kind == ConversationKind.SECRET || sourceChat?.noForwards == true) {
            postBanner("NO_FORWARDS_PROTECTED: 受保护会话或加密聊天禁止转发消息")
            return
        }
        if (targetChat?.isSecretChat == true || targetChat?.kind == ConversationKind.SECRET) {
            postBanner("E2EE_PLAINTEXT_FORBIDDEN: 禁止向加密聊天明文转发消息")
            return
        }
        val fromNum = fromChatId.toLongOrNull()
        val toNum = toChatId.toLongOrNull()
        val numIds = messageIds.mapNotNull { it.toLongOrNull() }
        if (!_state.value.isAuthenticated || fromNum == null || toNum == null || numIds.isEmpty()) {
            messageIds.forEach { mid ->
                val src = _state.value.messagesByChat[fromChatId]?.firstOrNull { it.id == mid }
                if (src != null) forwardMessage(src, toChatId)
            }
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("fromChatId", fromNum)
                .put("toChatId", toNum)
                .put("messageIds", JSONArray(numIds))
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.forwardMessagesBatch", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                postBanner("已批量转发 ${numIds.size} 条消息至「${targetChat?.title ?: toChatId}」")
                fetchServerMessagesForChat(toChatId, toNum, markReadAfterLoad = false)
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner(formatE2eeOrNetworkError("批量转发失败", err))
            }
        }
    }

    /**
     * K-F20 / C2-#9: NEVER prepend fake "【即时中文译文】" / "[Instant Translation · EN] " strings!
     * When authenticated on a numeric server chat/message, invoke `telegram.server.translateMessage` first;
     * otherwise (or if server translation is unsupported/unavailable) fall back to real Magpie LLM
     * (`magpie.chatComplete`) and fail honestly when unconfigured.
     */
    fun translateMessage(conversationId: String, messageId: String) {
        val target = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId } ?: return
        if (target.translatedText != null) {
            updateMessageInChat(conversationId, messageId) { it.copy(translatedText = null) }
            return
        }
        val isEn = _state.value.uiLanguage.startsWith("en", ignoreCase = true)
        val targetLangCode = if (isEn) "en" else "zh-CN"
        val targetLangLabel = if (isEn) "English" else "Simplified Chinese"
        val isAuthed = _state.value.isAuthenticated
        val numericChatId = conversationId.toLongOrNull()
        val numericMsgId = messageId.toLongOrNull()
        val capturedGen = generationFence.currentGeneration

        viewModelScope.launch {
            if (isAuthed && numericChatId != null && numericMsgId != null) {
                val serverResult = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.translateMessage",
                        JSONObject()
                            .put("chatId", numericChatId)
                            .put("messageId", numericMsgId)
                            .put("targetLang", targetLangCode)
                            .put("text", target.text),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                if (serverResult.isSuccess) {
                    val resp = serverResult.getOrNull()
                    val serverTranslated = resp?.optNullableString("translated_text")
                        ?: resp?.optNullableString("translatedText")
                        ?: resp?.optNullableString("translation")
                        ?: ""
                    if (serverTranslated.isNotBlank()) {
                        updateMessageInChat(conversationId, messageId) { it.copy(translatedText = serverTranslated.trim()) }
                        return@launch
                    }
                } else if (isUnauthorizedError(serverResult.exceptionOrNull())) {
                    handleUnauthorizedSession(serverResult.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                    return@launch
                }
            }

            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "magpie.chatComplete",
                    JSONObject().put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", "Translate the user message into $targetLangLabel. Output only the translation."))
                            .put(JSONObject().put("role", "user").put("content", target.text)),
                    ),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val reply = resp.optNonNullString("reply")
                    .ifBlank { resp.optNonNullString("content") }
                    .ifBlank { resp.optNonNullString("text") }
                    .trim()
                if (reply.isNotBlank()) {
                    updateMessageInChat(conversationId, messageId) { it.copy(translatedText = reply) }
                } else {
                    postBanner("翻译服务未返回有效译文")
                }
            }.onFailure { err ->
                postBanner("翻译服务未配置或调用失败：${err.message ?: "请先在 Magpie 网关配置 API Key"}")
            }
        }
    }

    fun sendSticker(conversationId: String, emoji: String, packTitle: String) {
        sendComposerMessage(conversationId, "$emoji")
    }

    fun sendGif(conversationId: String, gif: GifItemModel) {
        sendComposerMessage(conversationId, "${gif.previewGlyph} ${gif.title}")
    }

    fun sendPollOrQuiz(
        conversationId: String,
        question: String,
        options: List<String>,
        isAnonymous: Boolean,
        multipleAnswers: Boolean,
        isQuiz: Boolean,
        correctIndex: Int,
        explanation: String?,
    ) {
        val cleanOpts = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (question.isBlank() || cleanOpts.size < 2) return
        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        val numericChatId = conversationId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val payload = JSONObject()
                    .put("chatId", numericChatId)
                    .put("question", question.trim())
                    .put("options", JSONArray(cleanOpts))
                    .put("isAnonymous", isAnonymous)
                    .put("multipleChoice", multipleAnswers)
                    .put("isQuiz", isQuiz)
                    .put("clientNonce", nextClientNonce())
                if (isQuiz) payload.put("correctOptionId", correctIndex.coerceIn(0, cleanOpts.lastIndex))
                explanation?.trim()?.takeIf { it.isNotBlank() }?.let { payload.put("solution", it) }

                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.createPoll", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val pollObj = resp.optJSONObject("poll")
                    val pollId = pollObj?.optNonNullString("id")?.ifBlank { null }
                        ?: pollObj?.optLong("id")?.takeIf { it > 0L }?.toString()
                        ?: resp.optNonNullString("poll_id").ifBlank { null }
                    val msgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: "msg-poll-${UUID.randomUUID().toString().take(8)}"
                    val parsedPoll = parsePollObject(pollObj) ?: buildLocalPollModel(question, cleanOpts, isAnonymous, multipleAnswers, isQuiz, correctIndex, explanation)
                    val nowMs = System.currentTimeMillis()
                    appendMessageToChat(
                        conversationId,
                        TelegramMessageItem(
                            id = msgId,
                            conversationId = conversationId,
                            senderId = currentServerUserId?.toString() ?: actorId,
                            senderName = _state.value.activeAccount?.displayName ?: "我",
                            text = "📊 ${parsedPoll.question}",
                            contentType = "poll",
                            outgoing = true,
                            time = nowTimeLabel(nowMs),
                            timestampMs = nowMs,
                            deliveryState = "sent",
                            poll = parsedPoll,
                            pollId = pollId,
                        ),
                        clearDraft = false,
                    )
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        postBanner("创建投票失败：${err.message ?: "网络异常"}")
                    }
                }
            }
            return
        }

        val poll = buildLocalPollModel(question, cleanOpts, isAnonymous, multipleAnswers, isQuiz, correctIndex, explanation)
        appendMessageToChat(
            conversationId,
            TelegramMessageItem(
                id = "msg-poll-${UUID.randomUUID().toString().take(8)}",
                conversationId = conversationId,
                senderId = actorId,
                senderName = "我",
                text = "📊 ${poll.question}",
                contentType = "poll",
                outgoing = true,
                time = nowTimeLabel(),
                deliveryState = "sent",
                poll = poll,
            ),
            clearDraft = false,
        )
    }

    private fun buildLocalPollModel(
        question: String,
        cleanOpts: List<String>,
        isAnonymous: Boolean,
        multipleAnswers: Boolean,
        isQuiz: Boolean,
        correctIndex: Int,
        explanation: String?,
    ): TelegramPollModel {
        val correctId = if (isQuiz) "opt-${correctIndex.coerceIn(0, cleanOpts.lastIndex) + 1}" else null
        return TelegramPollModel(
            question = question.trim(),
            options = cleanOpts.mapIndexed { idx, label ->
                val id = "opt-${idx + 1}"
                TelegramPollOption(id = id, text = label, voterCount = 0, chosen = false, isCorrect = id == correctId)
            },
            isAnonymous = isAnonymous,
            multipleAnswers = multipleAnswers,
            isQuiz = isQuiz,
            correctOptionId = correctId,
            explanation = explanation?.trim()?.ifBlank { null },
        )
    }

    fun votePoll(conversationId: String, messageId: String, optionId: String) {
        val prevMsg = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId } ?: return
        val prevPoll = prevMsg.poll ?: return
        if (prevPoll.isQuiz && prevPoll.hasVoted) return

        val optionIdx = prevPoll.options.indexOfFirst { it.id == optionId }
        if (optionIdx < 0) return

        messagePollMutationEpoch["$conversationId:$messageId"] = chatMessagesEpochFor(conversationId).incrementAndGet()
        val optimisticOptions = prevPoll.options.map { opt ->
            when {
                opt.id == optionId && !opt.chosen -> opt.copy(chosen = true, voterCount = opt.voterCount + 1)
                opt.id == optionId && opt.chosen && !prevPoll.isQuiz -> opt.copy(chosen = false, voterCount = (opt.voterCount - 1).coerceAtLeast(0))
                !prevPoll.multipleAnswers && opt.chosen -> opt.copy(chosen = false, voterCount = (opt.voterCount - 1).coerceAtLeast(0))
                else -> opt
            }
        }
        updateMessageInChat(conversationId, messageId) { it.copy(poll = prevPoll.copy(options = optimisticOptions)) }

        val serverPollId = prevMsg.pollId
        if (_state.value.isAuthenticated && !serverPollId.isNullOrBlank()) {
            val capturedGen = generationFence.currentGeneration
            val chosenIndices = optimisticOptions.mapIndexedNotNull { idx, opt -> if (opt.chosen) idx else null }
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.votePoll",
                        JSONObject()
                            .put("pollId", serverPollId)
                            .put("optionIds", JSONArray(chosenIndices)),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val pollObj = resp.optJSONObject("poll") ?: resp
                    parsePollObject(pollObj)?.let { updated ->
                        updateMessageInChat(conversationId, messageId) { it.copy(poll = updated) }
                    }
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessageInChat(conversationId, messageId) { it.copy(poll = prevPoll) }
                        postBanner("投票提交失败：${err.message ?: "网络异常"}")
                    }
                }
            }
        }
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun canSendCurrentLocation(): Boolean {
        val fine = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun sendLocation(conversationId: String, latitude: Double, longitude: Double, venueTitle: String = "实时共享位置") {
        if (!canSendCurrentLocation()) {
            postBanner("未授予位置权限，无法发送定位信息")
            return
        }
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || (latitude == 0.0 && longitude == 0.0)) {
            postBanner("无效的经纬度坐标")
            return
        }
        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val localMsgId = "msg-loc-${clientNonce.takeLast(8)}"
        val numericChatId = conversationId.toLongOrNull()
        val isAuthedServerChat = _state.value.isAuthenticated && numericChatId != null
        val displayText = "📍 $venueTitle (${"%.5f".format(latitude)}, ${"%.5f".format(longitude)})"
        appendMessageToChat(
            conversationId,
            TelegramMessageItem(
                id = localMsgId,
                conversationId = conversationId,
                senderId = currentServerUserId?.toString() ?: actorId,
                senderName = _state.value.activeAccount?.displayName ?: "我",
                text = displayText,
                contentType = "location",
                outgoing = true,
                time = nowTimeLabel(nowMs),
                timestampMs = nowMs,
                deliveryState = if (isAuthedServerChat) "sending" else "sent",
                latitude = latitude,
                longitude = longitude,
                venueTitle = venueTitle,
                clientNonce = clientNonce,
            ),
            clearDraft = false,
        )
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val contentJson = JSONObject()
                    .put("type", "Location")
                    .put(
                        "data",
                        JSONObject()
                            .put("latitude", latitude)
                            .put("longitude", longitude)
                            .put("title", venueTitle),
                    )
                val payload = JSONObject()
                    .put("chatId", numericChatId)
                    .put("text", displayText)
                    .put("content", contentJson)
                    .put("clientNonce", clientNonce)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.sendMessage", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val serverMsgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: resp.optLong("id").takeIf { it > 0L }?.toString()
                        ?: localMsgId
                    val serverDateMs = resp.optLong("date_ms").takeIf { it > 0L } ?: nowMs
                    reconcileOutgoingMessageSent(conversationId, localMsgId, serverMsgId, serverDateMs)
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessageInChat(conversationId, localMsgId) { it.copy(deliveryState = "failed") }
                        postBanner("发送位置失败：${err.message ?: "网络异常"}")
                    }
                }
            }
        }
    }

    fun sendContactCard(conversationId: String, name: String, phone: String) {
        val cleanName = name.trim()
        if (cleanName.isBlank()) return
        val cleanPhone = phone.trim().ifBlank { null }
        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val localMsgId = "msg-ctc-${clientNonce.takeLast(8)}"
        val numericChatId = conversationId.toLongOrNull()
        val isAuthedServerChat = _state.value.isAuthenticated && numericChatId != null
        val displayText = if (cleanPhone != null) "👤 $cleanName ($cleanPhone)" else "👤 $cleanName"
        appendMessageToChat(
            conversationId,
            TelegramMessageItem(
                id = localMsgId,
                conversationId = conversationId,
                senderId = currentServerUserId?.toString() ?: actorId,
                senderName = _state.value.activeAccount?.displayName ?: "我",
                text = displayText,
                contentType = "contact",
                outgoing = true,
                time = nowTimeLabel(nowMs),
                timestampMs = nowMs,
                deliveryState = if (isAuthedServerChat) "sending" else "sent",
                contactName = cleanName,
                contactPhone = cleanPhone,
                clientNonce = clientNonce,
            ),
            clearDraft = false,
        )
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val spaceIdx = cleanName.indexOf(' ')
                val firstName = if (spaceIdx > 0) cleanName.substring(0, spaceIdx).trim() else cleanName
                val lastName = if (spaceIdx > 0) cleanName.substring(spaceIdx + 1).trim().takeIf { it.isNotEmpty() } else null
                val dataObj = JSONObject()
                    .put("first_name", firstName)
                    .put("phone_number", cleanPhone.orEmpty())
                if (lastName != null) {
                    dataObj.put("last_name", lastName)
                }
                val contentJson = JSONObject()
                    .put("type", "Contact")
                    .put("data", dataObj)
                val payload = JSONObject()
                    .put("chatId", numericChatId)
                    .put("text", displayText)
                    .put("content", contentJson)
                    .put("clientNonce", clientNonce)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.sendMessage", payload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess { resp ->
                    val serverMsgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: resp.optLong("id").takeIf { it > 0L }?.toString()
                        ?: localMsgId
                    val serverDateMs = resp.optLong("date_ms").takeIf { it > 0L } ?: nowMs
                    reconcileOutgoingMessageSent(conversationId, localMsgId, serverMsgId, serverDateMs)
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessageInChat(conversationId, localMsgId) { it.copy(deliveryState = "failed") }
                        postBanner("发送联系人名片失败：${err.message ?: "网络异常"}")
                    }
                }
            }
        }
    }

    private fun reconcileOutgoingMessageSent(
        conversationId: String,
        localMsgId: String,
        serverMsgId: String,
        serverDateMs: Long,
        mediaBlobId: String? = null,
        mediaThumbnailDataUrl: String? = null,
    ) {
        _state.update { cur ->
            val existingList = cur.messagesByChat[conversationId].orEmpty()
            val alreadyHasServerId = serverMsgId != localMsgId && existingList.any { it.id == serverMsgId }
            val localItem = existingList.firstOrNull { it.id == localMsgId }
            val updatedList = if (alreadyHasServerId) {
                val localWasRead = localItem?.deliveryState == "read"
                existingList.filterNot { it.id == localMsgId }.map { existing ->
                    if (existing.id == serverMsgId) {
                        existing.copy(
                            deliveryState = if (existing.deliveryState == "read" || localWasRead) "read" else "sent",
                            timestampMs = serverDateMs,
                            mediaBlobId = existing.mediaBlobId ?: mediaBlobId ?: localItem?.mediaBlobId,
                            mediaThumbnailDataUrl = existing.mediaThumbnailDataUrl ?: mediaThumbnailDataUrl ?: localItem?.mediaThumbnailDataUrl,
                        )
                    } else existing
                }
            } else {
                existingList.map { existing ->
                    if (existing.id == localMsgId) {
                        existing.copy(
                            id = serverMsgId,
                            deliveryState = if (existing.deliveryState == "read") "read" else "sent",
                            timestampMs = serverDateMs,
                            time = nowTimeLabel(serverDateMs),
                            mediaBlobId = mediaBlobId ?: existing.mediaBlobId,
                            mediaThumbnailDataUrl = mediaThumbnailDataUrl ?: existing.mediaThumbnailDataUrl,
                        )
                    } else existing
                }
            }
            cur.copy(messagesByChat = cur.messagesByChat + (conversationId to updatedList))
        }
    }

    fun ensureMediaCached(mediaId: String, mimeType: String? = null, onReady: ((CachedMediaState) -> Unit)? = null) =
        mediaVoiceController.ensureMediaCached(mediaId, mimeType, onReady)

    fun sendMediaAttachment(
        conversationId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        caption: String? = null,
    ) = mediaVoiceController.sendMediaAttachment(conversationId, fileName, mimeType, bytes, caption)

    fun sendMediaWithCaption(
        chatId: String,
        localUri: String,
        mimeType: String,
        fileName: String,
        caption: String?,
    ) = mediaVoiceController.sendMediaWithCaption(chatId, localUri, mimeType, fileName, caption)

    fun openMediaViewer(message: TelegramMessageItem?) =
        mediaVoiceController.openMediaViewer(message)

    fun loadMediaBlob(blobId: String, sizeBytes: Int, onResult: (Result<ByteArray>) -> Unit) =
        mediaVoiceController.loadMediaBlob(blobId, sizeBytes, onResult)

    fun clickInlineButton(
        conversationId: String,
        button: InlineKeyboardButtonModel,
        onOpenUrl: (String) -> Unit = {},
        onOpenMiniAppId: (String) -> Unit = {},
        messageId: String? = null,
    ) {
        when (button.kind) {
            InlineKeyboardButtonKind.URL -> onOpenUrl(button.payload)
            InlineKeyboardButtonKind.MINI_APP -> {
                if (button.payload == "global-dharma" || button.payload.isBlank()) {
                    navigateTo(TelegramSubScreen.GLOBAL_DHARMA)
                } else {
                    onOpenMiniAppId(button.payload)
                }
            }
            InlineKeyboardButtonKind.SWITCH_INLINE -> {
                updateDraft(conversationId, "@${button.payload.ifBlank { "MikaPhoneBot " }}")
            }
            InlineKeyboardButtonKind.MIKA_ACTION -> {
                when {
                    button.payload == "open_workspace" -> navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
                    button.payload == "stop_task" -> {
                        mikaBridge?.stopActiveTask()
                        clearMikaUnifiedTask(conversationId)
                        postBanner("已向 Mika 手机智能体发送停止信号")
                    }
                    button.payload.startsWith(TelegramMikaChannel.ACTION_CONFIRM_APPROVE_PREFIX) -> {
                        val (threadId, askId) = parseMikaConfirmPayload(
                            button.payload.removePrefix(TelegramMikaChannel.ACTION_CONFIRM_APPROVE_PREFIX),
                            fallbackThreadId = conversationId,
                        )
                        resolveMikaConfirmation(approved = true, threadId = threadId, askId = askId)
                    }
                    button.payload.startsWith(TelegramMikaChannel.ACTION_CONFIRM_DECLINE_PREFIX) -> {
                        val (threadId, askId) = parseMikaConfirmPayload(
                            button.payload.removePrefix(TelegramMikaChannel.ACTION_CONFIRM_DECLINE_PREFIX),
                            fallbackThreadId = conversationId,
                        )
                        resolveMikaConfirmation(approved = false, threadId = threadId, askId = askId)
                    }
                    else -> runWithMikaFromChat(conversationId, button.payload)
                }
            }
            InlineKeyboardButtonKind.CALLBACK -> {
                when (button.payload) {
                    "open:botfather" -> navigateTo(TelegramSubScreen.BOTFATHER)
                    "open:wallet" -> navigateTo(TelegramSubScreen.TON_WALLET)
                    "open:hermes" -> navigateTo(TelegramSubScreen.HERMES_STUDIO)
                    "open:magpie", "hermes:open_ai_providers" -> navigateTo(TelegramSubScreen.MAGPIE_GATEWAY)
                    "open:computer" -> navigateTo(TelegramSubScreen.CLOUD_COMPUTER)
                    else -> {
                        val numericChatId = conversationId.toLongOrNull()
                        val resolvedMsgId = messageId?.toLongOrNull()
                            ?: _state.value.messagesByChat[conversationId]?.lastOrNull { msg ->
                                msg.inlineKeyboard.any { row -> row.buttons.any { it.id == button.id && it.payload == button.payload } }
                            }?.id?.toLongOrNull()
                        if (!_state.value.isAuthenticated || numericChatId == null || resolvedMsgId == null) {
                            postBanner("回调按钮需要连接服务器会话")
                            return
                        }
                        val capturedGen = generationFence.currentGeneration
                        viewModelScope.launch {
                            val result = withContext(Dispatchers.IO) {
                                hostRequestResult(
                                    "telegram.server.sendCallbackQuery",
                                    JSONObject()
                                        .put("chatId", numericChatId)
                                        .put("messageId", resolvedMsgId)
                                        .put("callbackData", button.payload),
                                )
                            }
                            if (!generationFence.isCurrent(capturedGen)) return@launch
                            result.onSuccess { resp ->
                                val toast = resp.optNonNullString("toast").ifBlank { resp.optNonNullString("message") }
                                val updatedText = resp.optNullableString("updated_text")
                                val updatedKb = parseInlineKeyboard(resp.optJSONArray("inline_keyboard"))
                                if (updatedText != null || updatedKb != null) {
                                    chatMessagesEpochFor(conversationId).incrementAndGet()
                                    updateMessageInChat(conversationId, resolvedMsgId.toString()) { msg ->
                                        val (plain, ents) = if (updatedText != null) {
                                            TelegramEntitiesEngine.parseMarkdownAndAutoEntities(updatedText)
                                        } else msg.text to msg.entities
                                        msg.copy(
                                            text = plain,
                                            rawMarkdownText = updatedText ?: msg.rawMarkdownText,
                                            entities = ents,
                                            inlineKeyboard = updatedKb ?: msg.inlineKeyboard,
                                        )
                                    }
                                }
                                if (toast.isNotBlank()) postBanner(toast)
                            }.onFailure { err ->
                                if (isUnauthorizedError(err)) {
                                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                                } else {
                                    postBanner("机器人回调失败：${err.message ?: "网络异常"}")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun setChatTtl(conversationId: String, ttlSeconds: Int) {
        chatTtlMutationEpoch[conversationId] = chatsEpoch.incrementAndGet()
        var prevTtl = 0
        _state.update { current ->
            prevTtl = current.chats.firstOrNull { it.id == conversationId }?.ttlSeconds ?: 0
            current.copy(
                chats = current.chats.map { if (it.id == conversationId) it.copy(ttlSeconds = ttlSeconds) else it },
            )
        }
        val numericChatId = conversationId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.setChatTtl",
                        JSONObject().put("chatId", numericChatId).put("ttlSeconds", ttlSeconds.toLong()),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    postBanner(if (ttlSeconds <= 0) "已关闭自动销毁计时器" else "已设置消息自动销毁计时器")
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        _state.update { current ->
                            current.copy(
                                chats = current.chats.map { if (it.id == conversationId) it.copy(ttlSeconds = prevTtl) else it },
                                toastBanner = "设置自动销毁失败：${err.message ?: "网络异常"}",
                            )
                        }
                    }
                }
            }
        } else {
            postBanner(if (ttlSeconds <= 0) "已关闭自动销毁计时器" else "已设置消息自动销毁计时器")
        }
    }

    fun clearChatHistory(conversationId: String) {
        chatMessagesEpochFor(conversationId).incrementAndGet()
        chatPinsEpochFor(conversationId).incrementAndGet()
        chatsEpoch.incrementAndGet()
        var clearedMsgs: List<TelegramMessageItem> = emptyList()
        var clearedPins: List<String> = emptyList()
        _state.update { current ->
            clearedMsgs = current.messagesByChat[conversationId].orEmpty()
            clearedPins = current.chats.firstOrNull { it.id == conversationId }?.pinnedMessageIds.orEmpty()
            current.copy(
                messagesByChat = current.messagesByChat + (conversationId to emptyList()),
                chats = current.chats.map { c ->
                    if (c.id == conversationId) c.copy(pinnedMessageIds = emptyList()) else c
                },
            )
        }
        val numericChatId = conversationId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.clearChat", JSONObject().put("chatId", numericChatId))
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    postBanner("会话聊天记录已清空")
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        val restoreMsgs = clearedMsgs
                        val restorePins = clearedPins
                        _state.update { current ->
                            val existingMsgs = current.messagesByChat[conversationId].orEmpty()
                            val existingIds = existingMsgs.mapTo(HashSet()) { it.id }
                            val mergedMsgs = (existingMsgs + restoreMsgs.filterNot { it.id in existingIds })
                                .sortedWith(
                                    compareBy<TelegramMessageItem> { it.timestampMs }
                                        .thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                                )
                            val updatedChats = if (restorePins.isEmpty()) {
                                current.chats
                            } else {
                                current.chats.map { c ->
                                    if (c.id == conversationId) {
                                        c.copy(pinnedMessageIds = (restorePins + c.pinnedMessageIds).distinct())
                                    } else c
                                }
                            }
                            current.copy(
                                messagesByChat = current.messagesByChat + (conversationId to mergedMsgs),
                                chats = updatedChats,
                                toastBanner = "清空记录失败：${err.message ?: "网络异常"}",
                            )
                        }
                    }
                }
            }
        } else {
            postBanner("会话聊天记录已清空")
        }
    }

    fun leaveChat(conversationId: String) {
        chatsEpoch.incrementAndGet()
        val numericChatId = conversationId.toLongOrNull()
        var removedChat: TelegramChatItem? = null
        _state.update { current ->
            removedChat = current.chats.firstOrNull { it.id == conversationId }
            current.copy(
                chats = current.chats.filterNot { it.id == conversationId },
                activeChatId = if (current.activeChatId == conversationId) null else current.activeChatId,
                subScreen = if (current.activeChatId == conversationId) TelegramSubScreen.HOME else current.subScreen,
            )
        }
        if (_state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.leaveChat", JSONObject().put("chatId", numericChatId))
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                result.onSuccess {
                    postBanner("已退出该会话")
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        val restore = removedChat
                        _state.update { cur ->
                            val nextChats = if (restore != null && cur.chats.none { it.id == restore.id }) {
                                sortTelegramChats(cur.chats + restore)
                            } else cur.chats
                            cur.copy(chats = nextChats, toastBanner = "退出会话失败：${err.message ?: "网络异常"}")
                        }
                    }
                }
            }
        }
    }

    fun exportChatHistory(conversationId: String, format: String): File? {
        val chat = _state.value.chats.firstOrNull { it.id == conversationId } ?: return null
        val messages = _state.value.messagesByChat[conversationId].orEmpty()
        return runCatching {
            val dir = File(appContext.cacheDir, "fabushi-media").apply { mkdirs() }
            val ext = if (format.equals("html", ignoreCase = true)) "html" else "json"
            val outFile = File(dir, "telegram-export-${chat.id}.$ext")
            val content = if (ext == "json") {
                val arr = JSONArray()
                messages.forEach { m ->
                    arr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("sender", m.senderName)
                            .put("time", m.time)
                            .put("type", m.contentType)
                            .put("text", m.text),
                    )
                }
                JSONObject().put("chatTitle", chat.title).put("messageCount", messages.size).put("messages", arr).toString(2)
            } else {
                buildString {
                    append("<!doctype html><html><head><meta charset='utf-8'><title>${chat.title}</title></head><body>")
                    append("<h2>${chat.title} · 导出记录 (${messages.size} 条)</h2><hr/>")
                    messages.forEach { m ->
                        append("<p><b>${m.senderName}</b> <small>[${m.time}]</small><br/>${m.text}</p>")
                    }
                    append("</body></html>")
                }
            }
            outFile.writeText(content)
            _state.update { it.copy(toastBanner = "已导出 ${messages.size} 条记录至 ${outFile.name}") }
            refreshLocalMediaCacheMbAsync()
            outFile
        }.getOrNull()
    }

    /**
     * K-F13: Query real server /api/v1/chats/{id}/statistics or fixed Rust telegram.messaging.channelStats.
     * NEVER fabricate 12,840 subscribers or fake growth bars!
     */
    fun openChannelStats(conversationId: String?) {
        if (conversationId == null) {
            _state.update { it.copy(channelStatsSnapshot = null) }
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val numericId = conversationId.toLongOrNull()
                if (_state.value.isAuthenticated && numericId != null) {
                    val srv = hostRequestResult("telegram.server.channelStats", JSONObject().put("chatId", numericId))
                    if (srv.isSuccess) srv else hostRequestResult("telegram.messaging.channelStats", JSONObject().put("conversationId", conversationId))
                } else {
                    hostRequestResult("telegram.messaging.channelStats", JSONObject().put("conversationId", conversationId))
                }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val barsArr = resp.optJSONArray("dailyViewsBars") ?: resp.optJSONArray("daily_views")
                val bars = buildList {
                    if (barsArr != null) {
                        for (i in 0 until barsArr.length()) add(barsArr.optInt(i, 0))
                    }
                }
                val subs = resp.optInt("subscribers", resp.optInt("member_count", 0))
                val avgViews = resp.optInt("avgViewsPerPost", resp.optInt("totalMessages", 0))
                _state.update {
                    it.copy(
                        channelStatsSnapshot = ChannelStatisticsSnapshot(
                            conversationId = conversationId,
                            subscribers = subs,
                            growth7dPercent = resp.optDouble("growth7dPercent", 0.0),
                            notificationsEnabledPercent = resp.optDouble("notificationsEnabledPercent", 0.0),
                            avgViewsPerPost = avgViews,
                            sharesPerPost = resp.optInt("sharesPerPost", 0),
                            reactionsPerPost = resp.optInt("reactionsPerPost", 0),
                            dailyViewsBars = bars,
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(channelStatsSnapshot = null, toastBanner = "频道统计暂不可用：${err.message ?: "无统计数据"}") }
            }
        }
    }

    fun openDiscussionSheet(message: TelegramMessageItem?) {
        _state.update { it.copy(discussionSheetMessage = message) }
    }

    fun postDiscussionComment(rootMessage: TelegramMessageItem, commentText: String) {
        val clean = commentText.trim().ifBlank { return }
        val comment = TelegramMessageItem(
            id = "cmt-${UUID.randomUUID().toString().take(8)}",
            conversationId = rootMessage.conversationId,
            senderId = currentServerUserId?.toString() ?: actorId,
            senderName = _state.value.activeAccount?.displayName ?: "我",
            text = clean,
            outgoing = true,
            time = nowTimeLabel(),
            deliveryState = "sent",
        )
        _state.update { current ->
            val existing = current.discussionCommentsByMessage[rootMessage.id].orEmpty() + comment
            val updatedChatMsgs = current.messagesByChat[rootMessage.conversationId].orEmpty().map {
                if (it.id == rootMessage.id) it.copy(commentsCount = (it.commentsCount ?: 0) + 1) else it
            }
            current.copy(
                discussionCommentsByMessage = current.discussionCommentsByMessage + (rootMessage.id to existing),
                messagesByChat = current.messagesByChat + (rootMessage.conversationId to updatedChatMsgs),
            )
        }
    }

    // ------------------------------------------------------------------------
    // Voice Waveform & Media Playback (Delegated to TelegramMediaVoiceController)
    // ------------------------------------------------------------------------

    fun toggleComposerRecordMode() = mediaVoiceController.toggleComposerRecordMode()

    fun startVoiceOrVideoRecording() = mediaVoiceController.startVoiceOrVideoRecording()

    fun startHandsFreeVoiceRecording(chatId: String) = mediaVoiceController.startHandsFreeVoiceRecording(chatId)

    fun updateRecordingDrag(dx: Float, dy: Float) = mediaVoiceController.updateRecordingDrag(dx, dy)

    fun cancelRecording() = mediaVoiceController.cancelRecording()

    fun finishAndSendRecording(conversationId: String) = mediaVoiceController.finishAndSendRecording(conversationId)

    fun playOrToggleAudioMessage(message: TelegramMessageItem, startFraction: Float? = null) =
        mediaVoiceController.playOrToggleAudioMessage(message, startFraction)

    fun seekAudioPlayback(fraction: Float) = mediaVoiceController.seekAudioPlayback(fraction)

    fun cycleAudioSpeed() = mediaVoiceController.cycleAudioSpeed()

    fun stopAudioPlayback() = mediaVoiceController.stopAudioPlayback()

    // ------------------------------------------------------------------------
    // VoIP Calls & VAD (Contract #19, K-F14: Honest Fail-Closed — Zero Fake Calls/VAD)
    // ------------------------------------------------------------------------

    fun startCall(conversationId: String, peerTitle: String, video: Boolean, groupCall: Boolean = false) {
        callTimerJob?.cancel()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    if (groupCall) "telegram.calls.joinGroupCall" else "telegram.calls.startCall",
                    JSONObject().put("conversationId", conversationId).put("video", video),
                )
            }
            result.onFailure { err ->
                _state.update {
                    it.copy(
                        callState = TelegramCallUiState(phase = CallPhase.IDLE),
                        toastBanner = "实时语音/视频通话暂不可用：${err.message ?: "CALL_TRANSPORT_UNAVAILABLE"}",
                    )
                }
            }.onSuccess { resp ->
                val callId = resp.optNonNullString("callId").ifBlank {
                    _state.update { it.copy(callState = TelegramCallUiState(), toastBanner = "CALL_TRANSPORT_UNAVAILABLE") }
                    return@onSuccess
                }
                val emojis = CallsEmojiFingerprint.deriveCallEmojis("$callId:$conversationId:$actorId")
                _state.update {
                    it.copy(
                        callState = TelegramCallUiState(
                            phase = CallPhase.OUTGOING_RINGING,
                            callId = callId,
                            conversationId = conversationId,
                            peerTitle = peerTitle,
                            isGroupCall = groupCall,
                            isVideoCall = video,
                            emojiFingerprint = emojis,
                            participants = emptyList(),
                        ),
                    )
                }
            }
        }
    }

    fun toggleCallMute() {
        _state.update { it.copy(callState = it.callState.copy(isMuted = !it.callState.isMuted)) }
    }

    fun toggleCallVideo() {
        _state.update { it.copy(callState = it.callState.copy(isVideoCall = !it.callState.isVideoCall)) }
    }

    fun toggleCallScreenShare() {
        postBanner("实时通话屏幕共享暂不可用 (CALL_TRANSPORT_UNAVAILABLE)")
    }

    fun toggleCallSpeaker() {
        _state.update { it.copy(callState = it.callState.copy(isSpeakerOn = !it.callState.isSpeakerOn)) }
    }

    fun setCallMinimized(minimized: Boolean) {
        _state.update { it.copy(callState = it.callState.copy(isMinimized = minimized)) }
    }

    fun endCall() {
        callTimerJob?.cancel()
        val ended = _state.value.callState
        if (ended.phase == CallPhase.IDLE) return
        viewModelScope.launch(Dispatchers.IO) {
            hostRequestResult("telegram.calls.endCall", JSONObject().put("callId", ended.callId))
        }
        _state.update { it.copy(callState = TelegramCallUiState()) }
    }

    fun setTalkModeOrbVisible(visible: Boolean) {
        _state.update {
            it.copy(
                talkOrbState = it.talkOrbState.copy(
                    visible = visible,
                    phase = TalkVadPhase.LISTENING,
                    vadLatencyMs = 0,
                    rmsLevel = 0f,
                ),
            )
        }
    }

    fun triggerTalkModeBargeIn() {
        _state.update {
            it.copy(
                talkOrbState = it.talkOrbState.copy(
                    phase = TalkVadPhase.LISTENING,
                    vadLatencyMs = 0,
                    assistantReply = "",
                ),
                toastBanner = "端侧实时语音通话通道未就绪，请传入真实 PCM 音频帧",
            )
        }
    }

    fun submitTalkModeUtterance(utterance: String) {
        val clean = utterance.trim().ifBlank { return }
        _state.update {
            it.copy(
                talkOrbState = it.talkOrbState.copy(
                    phase = TalkVadPhase.AI_THINKING,
                    userTranscript = clean,
                    vadLatencyMs = 0,
                ),
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "magpie.chatComplete",
                    JSONObject().put(
                        "messages",
                        JSONArray().put(JSONObject().put("role", "user").put("content", clean)),
                    ),
                )
            }
            result.onSuccess { resp ->
                val reply = resp.optNonNullString("reply")
                    .ifBlank { resp.optNonNullString("content") }
                    .ifBlank { resp.optNonNullString("text") }
                _state.update {
                    it.copy(
                        talkOrbState = it.talkOrbState.copy(
                            phase = TalkVadPhase.AI_SPEAKING,
                            assistantReply = reply,
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        talkOrbState = it.talkOrbState.copy(
                            phase = TalkVadPhase.LISTENING,
                            assistantReply = "",
                        ),
                        toastBanner = "语音对话不可用：${err.message ?: "请先配置 Magpie API Key"}",
                    )
                }
            }
        }
    }

    /**
     * Contract #19: Real PCM feed to telegram.calls.vadFeedPcm ({pcmSamples, ttsPlaying}).
     */
    fun feedVadPcm(samples: IntArray, ttsPlaying: Boolean = false): JSONObject? {
        val arr = JSONArray()
        samples.forEach { arr.put(it) }
        val result = hostRequestResult(
            "telegram.calls.vadFeedPcm",
            JSONObject().put("pcmSamples", arr).put("ttsPlaying", ttsPlaying),
        )
        return result.getOrNull()?.also { resp ->
            _state.update { cur ->
                cur.copy(
                    talkOrbState = cur.talkOrbState.copy(
                        vadLatencyMs = resp.optInt("detectionLatencyMs", 0),
                        rmsLevel = resp.optDouble("peakRms", 0.0).toFloat(),
                        phase = if (resp.optBoolean("bargeInTriggered", false)) TalkVadPhase.USER_SPEAKING else cur.talkOrbState.phase,
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------------
    // TON Wallet (Contracts #4, #5, #6, #7, K-F15: Real Ed25519 v4r2 + Fail-Closed)
    // ------------------------------------------------------------------------

    fun createNewTonWallet() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("wallet.createWallet", JSONObject().put("label", "Fabushi TON Wallet"))
            }
            result.onSuccess { resp ->
                val address = resp.optNonNullString("address").ifBlank { resp.optNonNullString("addressNonBounceable") }
                val mnemonicArr = resp.optJSONArray("mnemonic")
                val words = buildList {
                    if (mnemonicArr != null) {
                        for (i in 0 until mnemonicArr.length()) {
                            mnemonicArr.optNonNullString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                val balanceTon = resp.optLong("balanceNanotons", 0L).toDouble() / 1_000_000_000.0
                _state.update {
                    it.copy(
                        tonWallet = it.tonWallet.copy(
                            initialized = address.isNotBlank(),
                            addressFriendly = address,
                            mnemonicWords = words,
                            tonBalance = balanceTon,
                            starsBalance = resp.optLong("starsBalance", 0L),
                            collectibles = emptyList(),
                            statusBanner = "已通过 Rust Ed25519 + BIP39 创建 v4r2 钱包",
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("创建 TON 钱包失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun importTonMnemonic(wordsRaw: String) {
        val words = wordsRaw.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size != 24) {
            postBanner("请输入完整的 24 个 BIP39 助记词（当前 ${words.size} 个）")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("wallet.importMnemonic", JSONObject().put("mnemonic", words.joinToString(" ")))
            }
            result.onSuccess { resp ->
                val address = resp.optNonNullString("address").ifBlank { resp.optNonNullString("addressNonBounceable") }
                val balanceTon = resp.optLong("balanceNanotons", 0L).toDouble() / 1_000_000_000.0
                _state.update {
                    it.copy(
                        tonWallet = it.tonWallet.copy(
                            initialized = address.isNotBlank(),
                            addressFriendly = address,
                            mnemonicWords = words,
                            tonBalance = balanceTon,
                            starsBalance = resp.optLong("starsBalance", 0L),
                            statusBanner = "24 词助记词钱包导入成功",
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("导入助记词失败：${err.message ?: "无效助记词"}")
            }
        }
    }

    /**
     * Contract #5: wallet.sendTon expects {to, amountNanotons: Long, comment, broadcast: true}.
     */
    fun sendTonTransfer(recipient: String, amountTon: Double, memo: String) {
        val cleanRecipient = recipient.trim()
        if (cleanRecipient.isBlank() || !amountTon.isFinite() || amountTon <= 0.0) {
            postBanner("请检查收款地址与转账金额")
            return
        }
        val amountNanotons = runCatching {
            BigDecimal(amountTon.toString())
                .multiply(BigDecimal(1_000_000_000L))
                .setScale(0, RoundingMode.DOWN)
                .longValueExact()
        }.getOrNull()
        if (amountNanotons == null || amountNanotons <= 0L) {
            postBanner("无效的转账金额（超出允许范围）")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "wallet.sendTon",
                    JSONObject()
                        .put("to", cleanRecipient)
                        .put("amountNanotons", amountNanotons)
                        .put("comment", memo)
                        .put("broadcast", true),
                )
            }
            result.onSuccess { resp ->
                val newBalanceTon = resp.optLong("newBalanceNanotons", 0L).toDouble() / 1_000_000_000.0
                val tx = TonTransactionItem(
                    id = resp.optNonNullString("txId").ifBlank { "tx-${UUID.randomUUID().toString().take(8)}" },
                    direction = "out",
                    title = "发送 TON",
                    peerAddress = cleanRecipient,
                    amountLabel = "-%.4f TON".format(amountTon),
                    asset = "TON",
                    timestampLabel = nowTimeLabel(),
                    memo = memo,
                    bocHash = resp.optNonNullString("bocHashHex", ""),
                )
                _state.update { cur ->
                    cur.copy(
                        tonWallet = cur.tonWallet.copy(
                            tonBalance = newBalanceTon,
                            transactions = listOf(tx) + cur.tonWallet.transactions,
                            statusBanner = "TON 交易已签名广播",
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        tonWallet = cur.tonWallet.copy(statusBanner = "转账失败：${err.message}"),
                        toastBanner = "TON 转账失败：${err.message ?: "余额不足或网络异常"}",
                    )
                }
            }
        }
    }

    fun swapTonToUsdt(tonAmount: Double) {
        // K-F15: Zero fake 5.42 USDT rate or STON.fi fabrication!
        _state.update { cur ->
            cur.copy(
                tonWallet = cur.tonWallet.copy(statusBanner = "链上 DEX 闪兑暂未接入真实合约执行"),
                toastBanner = "链上 DEX 闪兑暂未接入真实合约执行",
            )
        }
    }

    fun stakeTon(tonAmount: Double) {
        // K-F15: Zero fake staking mutation!
        _state.update { cur ->
            cur.copy(
                tonWallet = cur.tonWallet.copy(statusBanner = "链上流动性质押暂未接入真实合约执行"),
                toastBanner = "链上流动性质押暂未接入真实合约执行",
            )
        }
    }

    fun emulateTonConnectUri(uri: String) {
        // Contract #7: Never fabricate fake Fabushi Dharma Merit Vault preview or debit balance
        val clean = uri.trim()
        if (clean.isBlank()) {
            postBanner("TonConnect URI 为空")
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("wallet.tonConnectApprove", JSONObject().put("manifestUrl", clean))
            }
            result.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        tonWallet = cur.tonWallet.copy(
                            pendingTonConnect = null,
                            statusBanner = "TonConnect 暂不可用：${err.message ?: "TONCONNECT_UNAVAILABLE"}",
                        ),
                        toastBanner = "TonConnect 暂不可用：${err.message ?: "TONCONNECT_UNAVAILABLE"}",
                    )
                }
            }
        }
    }

    fun resolveTonConnect(approve: Boolean) {
        if (!approve) {
            _state.update { cur ->
                cur.copy(
                    tonWallet = cur.tonWallet.copy(
                        pendingTonConnect = null,
                        statusBanner = "已拒绝 TonConnect 请求",
                    ),
                )
            }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("wallet.tonConnectApprove", JSONObject())
            }
            result.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        tonWallet = cur.tonWallet.copy(
                            pendingTonConnect = null,
                            statusBanner = "TonConnect 签名失败：${err.message ?: "TONCONNECT_UNAVAILABLE"}",
                        ),
                        toastBanner = "TonConnect 不可用：${err.message ?: "TONCONNECT_UNAVAILABLE"}",
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Global Dharma MiniApp (Contract #12, K-F16: Real concap.csv & Fail-Closed AI)
    // ------------------------------------------------------------------------

    fun selectDharmaCountry(code: String) {
        _state.update { it.copy(globalDharma = it.globalDharma.copy(selectedCountryCode = code)) }
    }

    fun offerDharmaToCountry(targetCode: String, blessingNote: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "fabushiMiniapp.offerDharma",
                    JSONObject().put("countryCode", targetCode).put("count", 1),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    val target = cur.globalDharma.countries.firstOrNull { it.code == targetCode }
                    val arc = target?.let {
                        OfferingArc(
                            id = "arc-${System.nanoTime()}",
                            fromLat = 35.86,
                            fromLon = 104.19,
                            toLat = it.latitude,
                            toLon = it.longitude,
                            createdAtMs = System.currentTimeMillis(),
                            label = blessingNote.ifBlank { it.nameZh },
                        )
                    }
                    val updatedCountries = cur.globalDharma.countries.map {
                        if (it.code == targetCode) it.copy(offeringsCount = it.offeringsCount + 1, lampLitByMe = true) else it
                    }
                    cur.copy(
                        globalDharma = cur.globalDharma.copy(
                            countries = updatedCountries,
                            selectedCountryCode = targetCode,
                            activeArcs = if (arc != null) (cur.globalDharma.activeArcs + arc).takeLast(8) else cur.globalDharma.activeArcs,
                            totalGlobalOfferings = cur.globalDharma.totalGlobalOfferings + 1,
                        ),
                        toastBanner = "已向 ${target?.nameZh ?: targetCode} 供养祈福心灯",
                    )
                }
            }.onFailure { err ->
                postBanner("供养心灯失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun recordPrayerWheelRevolution(revolutionsDelta: Int = 1) {
        if (revolutionsDelta <= 0) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("fabushiMiniapp.spinPrayerWheel", JSONObject().put("rotations", revolutionsDelta))
            }
            result.onSuccess { resp ->
                _state.update { cur ->
                    val d = cur.globalDharma
                    cur.copy(
                        globalDharma = d.copy(
                            prayerWheelSpins = resp.optLong("wheelRotations", d.prayerWheelSpins + revolutionsDelta),
                            mantraCount = d.mantraCount + revolutionsDelta * 8L,
                            myMeritPoints = resp.optLong("totalMeritPoints", d.myMeritPoints),
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("转经轮记录失败：${err.message}")
            }
        }
    }

    fun tapWoodenFish() {
        _state.update { cur ->
            val d = cur.globalDharma
            cur.copy(globalDharma = d.copy(woodenFishHits = d.woodenFishHits + 1))
        }
    }

    fun completePracticeMinutes(minutes: Int) {
        if (minutes <= 0) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("fabushiMiniapp.recordPractice", JSONObject().put("durationSeconds", minutes.toLong() * 60L))
            }
            result.onSuccess { resp ->
                _state.update { cur ->
                    val d = cur.globalDharma
                    cur.copy(
                        globalDharma = d.copy(
                            practiceMinutesTotal = d.practiceMinutesTotal + minutes,
                            myMeritPoints = resp.optLong("totalMeritPoints", d.myMeritPoints),
                        ),
                        toastBanner = "已记录 $minutes 分钟禅修共修",
                    )
                }
            }.onFailure { err ->
                postBanner("记录共修失败：${err.message}")
            }
        }
    }

    fun askDharmaAi(question: String) {
        val clean = question.trim().ifBlank { return }
        _state.update { cur ->
            cur.copy(globalDharma = cur.globalDharma.copy(aiDharmaMessages = cur.globalDharma.aiDharmaMessages + (true to clean)))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("fabushiMiniapp.aiDharmaChat", JSONObject().put("prompt", clean))
            }
            result.onSuccess { resp ->
                val answer = resp.optNonNullString("reply").trim()
                if (answer.isNotBlank()) {
                    _state.update { cur ->
                        cur.copy(globalDharma = cur.globalDharma.copy(aiDharmaMessages = cur.globalDharma.aiDharmaMessages + (false to answer)))
                    }
                } else {
                    postBanner("AI 法义问答未返回内容")
                }
            }.onFailure { err ->
                // K-F16: ZERO Heart Sutra fallback!
                postBanner("AI 问答不可用：${err.message ?: "请先在 Magpie 网关配置 API Key"}")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Real Bots, Fabushi AI Bots & Coding Agents (F10, K-F2..K-F4)
    // ------------------------------------------------------------------------

    fun refreshServerBots() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = botsEpoch.get()
        viewModelScope.launch {
            val (myBots, fabushiBots) = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listMyBots").getOrNull() to
                    hostRequestResult("telegram.server.listFabushiBots").getOrNull()
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            if (myBots != null || fabushiBots != null) {
                val merged = mergeServerBots(myBots, fabushiBots)
                _state.update { cur ->
                    if (botsEpoch.get() != capturedEpoch) cur
                    else cur.copy(
                        fabushiBots = merged,
                        codingAgentBots = merged.mapNotNull { it.codingAgent },
                        chats = syncFabushiBotsToChats(cur.chats, merged),
                    )
                }
            }
        }
    }

    fun createServerBot(
        displayName: String,
        username: String,
        description: String = "",
        avatarShape: String? = null,
        avatarColor: String? = null,
    ) {
        val cleanName = displayName.trim()
        val cleanUsername = username.trim().trimStart('@')
        if (cleanName.isBlank() || cleanUsername.isBlank()) {
            postBanner("请输入有效的机器人名称和用户名")
            return
        }
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再创建机器人")
            return
        }
        botsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("displayName", cleanName)
                .put("username", cleanUsername)
                .put("description", description.trim())
            avatarShape?.let { payload.put("avatarShape", it) }
            avatarColor?.let { payload.put("avatarColor", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.createBot", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val token = resp.optNonNullString("bot_token").ifBlank { resp.optNonNullString("token") }.ifBlank { null }
                val botObj = resp.optJSONObject("bot") ?: resp
                val botItem = parseFabushiBotDto(botObj, isFabushi = false)
                _state.update { cur ->
                    cur.copy(
                        fabushiBots = if (botItem != null) listOf(botItem) + cur.fabushiBots.filterNot { it.botUserId == botItem.botUserId } else cur.fabushiBots,
                        lastCreatedBotToken = token,
                        toastBanner = "机器人 $cleanName (@$cleanUsername) 已由服务器创建",
                    )
                }
                refreshAllFromHost()
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("创建机器人失败：${err.message ?: "服务器拒绝请求"}")
                }
            }
        }
    }

    fun createCompanionBot(name: String, description: String, handleHint: String = "") {
        createFabushiBot(displayName = name, username = handleHint, description = description)
    }

    fun createFabushiBot(
        displayName: String,
        username: String = "",
        description: String = "",
        avatarShape: String? = null,
        avatarColor: String? = null,
        preferredModel: String? = null,
        approvalMode: String? = null,
        codingAgent: JSONObject? = null,
        openAfterCreate: Boolean = false,
        avatarExpression: String? = null,
        initialDraftPrompt: String? = null,
    ) {
        val cleanName = displayName.trim()
        if (cleanName.isBlank()) return
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再创建 Fabushi 智能体")
            return
        }
        val normalizedExpr = avatarExpression?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedStarterDraft = initialDraftPrompt?.trim()?.takeIf { it.isNotEmpty() }
        botsEpoch.incrementAndGet()
        chatsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("displayName", cleanName)
                .put("description", description.trim())
            username.trim().trimStart('@').takeIf { it.isNotBlank() }?.let { payload.put("username", it) }
            avatarShape?.let { payload.put("avatarShape", it) }
            avatarColor?.let { payload.put("avatarColor", it) }
            normalizedExpr?.let { payload.put("avatarExpression", it) }
            preferredModel?.let { payload.put("preferredModel", it) }
            approvalMode?.let { payload.put("approvalMode", it) }
            codingAgent?.let { payload.put("codingAgent", it) }

            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.createFabushiBot", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val token = resp.optNonNullString("bot_token").ifBlank { resp.optNonNullString("token") }.ifBlank { null }
                val botObj = resp.optJSONObject("bot") ?: resp
                val parsedItem = parseFabushiBotDto(botObj, isFabushi = true)
                val effectiveExpr = normalizedExpr ?: parsedItem?.avatarExpression
                if (!effectiveExpr.isNullOrBlank()) {
                    persistBotAvatarExpression(
                        listOfNotNull(
                            parsedItem?.botUserId?.takeIf { it > 0L }?.toString(),
                            parsedItem?.agentId,
                            parsedItem?.username,
                            username.trim().trimStart('@'),
                        ),
                        effectiveExpr,
                    )
                }
                val companionChatId = resp.optLong("companion_chat_id").takeIf { it > 0L }
                    ?: botObj.optLong("companion_chat_id").takeIf { it > 0L }
                    ?: parsedItem?.companionChatId
                val botItem = parsedItem?.copy(
                    companionChatId = companionChatId ?: parsedItem.companionChatId,
                    avatarExpression = effectiveExpr ?: parsedItem.avatarExpression,
                )
                _state.update { cur ->
                    val nextBots = if (botItem != null) {
                        listOf(botItem) + cur.fabushiBots.filterNot { it.botUserId == botItem.botUserId }
                    } else cur.fabushiBots
                    val nextCoding = nextBots.mapNotNull { it.codingAgent }
                    val nextChats = if (companionChatId != null && botItem != null && cur.chats.none { it.id == companionChatId.toString() }) {
                        val nowMs = System.currentTimeMillis()
                        sortTelegramChats(
                            listOf(
                                TelegramChatItem(
                                    id = companionChatId.toString(),
                                    title = botItem.displayName,
                                    subtitle = "@${botItem.username.trimStart('@')}",
                                    preview = botItem.description,
                                    time = nowTimeLabel(nowMs),
                                    kind = ConversationKind.DIRECT,
                                    isBot = true,
                                    isCompanionGhost = true,
                                    online = false,
                                    username = "@${botItem.username.trimStart('@')}",
                                    botExecutionState = botItem.executionState,
                                    avatarShape = botItem.avatarShape,
                                    avatarColor = botItem.avatarColor,
                                    avatarExpression = effectiveExpr ?: botItem.avatarExpression,
                                    peerUserId = botItem.botUserId,
                                    peerBio = botItem.description.ifBlank { null },
                                    lastMessageAtMs = nowMs,
                                ),
                            ) + cur.chats,
                        )
                    } else cur.chats
                    cur.copy(
                        fabushiBots = nextBots,
                        codingAgentBots = nextCoding,
                        chats = nextChats,
                        lastCreatedBotToken = token,
                        toastBanner = "已创建智能体「${botItem?.displayName ?: cleanName}」",
                    )
                }
                if (openAfterCreate && botItem != null) {
                    openBotChat(botItem)
                    if (normalizedStarterDraft != null) {
                        val targetCid = companionChatId?.toString() ?: _state.value.activeChatId
                        if (!targetCid.isNullOrBlank()) {
                            updateDraft(targetCid, normalizedStarterDraft)
                        }
                    }
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("创建智能体失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    private fun botAvatarExpressionPrefKey(botKey: String): String =
        "bot_avatar_expr_${botKey.trim().lowercase(java.util.Locale.ROOT)}"

    internal fun persistBotAvatarExpression(botKeys: List<String>, expression: String?) {
        val clean = expression?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val editor = prefs.edit()
        botKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { key ->
            editor.putString(botAvatarExpressionPrefKey(key), clean)
        }
        editor.apply()
    }

    internal fun loadPersistedBotAvatarExpression(vararg botKeys: String?): String? {
        for (raw in botKeys) {
            val key = raw?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val saved = prefs.getString(botAvatarExpressionPrefKey(key), null)?.trim()
            if (!saved.isNullOrEmpty()) return saved
        }
        return null
    }

    fun patchFabushiBot(
        botId: String,
        displayName: String? = null,
        description: String? = null,
        avatarShape: String? = null,
        avatarColor: String? = null,
        preferredModel: String? = null,
        approvalMode: String? = null,
        codingAgent: JSONObject? = null,
        thinkingLevel: String? = null,
        toolsetPreset: String? = null,
        avatarExpression: String? = null,
    ) {
        if (!_state.value.isAuthenticated || botId.isBlank()) {
            postBanner("需要登录服务器账号才能更新智能体配置")
            return
        }
        val normalizedExpr = avatarExpression?.trim()?.takeIf { it.isNotEmpty() }
        botsEpoch.incrementAndGet()
        chatsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject().put("botId", botId)
            displayName?.let { payload.put("displayName", it) }
            description?.let { payload.put("description", it) }
            avatarShape?.let { payload.put("avatarShape", it) }
            avatarColor?.let { payload.put("avatarColor", it) }
            preferredModel?.let { payload.put("preferredModel", it) }
            approvalMode?.let { payload.put("approvalMode", it) }
            codingAgent?.let { payload.put("codingAgent", it) }
            thinkingLevel?.let { payload.put("thinkingLevel", it) }
            toolsetPreset?.let { payload.put("toolsetPreset", it) }
            normalizedExpr?.let { payload.put("avatarExpression", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.patchFabushiBot", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val botObj = resp.optJSONObject("bot") ?: resp
                val parsedUpdated = parseFabushiBotDto(botObj, isFabushi = true)
                val effectiveExpr = normalizedExpr ?: parsedUpdated?.avatarExpression
                if (effectiveExpr != null) {
                    persistBotAvatarExpression(
                        listOfNotNull(
                            botId,
                            parsedUpdated?.botUserId?.takeIf { it > 0L }?.toString(),
                            parsedUpdated?.agentId,
                            parsedUpdated?.username,
                        ),
                        effectiveExpr,
                    )
                }
                val updated = parsedUpdated?.copy(avatarExpression = effectiveExpr ?: parsedUpdated.avatarExpression)
                _state.update { cur ->
                    val nextBots = if (updated != null) {
                        val matchesBot: (FabushiBotItem) -> Boolean = {
                            it.botUserId == updated.botUserId || (updated.agentId.isNotBlank() && it.agentId == updated.agentId)
                        }
                        val exists = cur.fabushiBots.any(matchesBot)
                        if (exists) cur.fabushiBots.map { if (matchesBot(it)) updated else it }
                        else listOf(updated) + cur.fabushiBots
                    } else if (effectiveExpr != null) {
                        cur.fabushiBots.map { b ->
                            val matchesId = b.botUserId.toString() == botId || b.agentId == botId || matchesBotUsername(b.username, botId)
                            if (matchesId) b.copy(avatarExpression = effectiveExpr) else b
                        }
                    } else cur.fabushiBots
                    val nextChats = if (updated != null) {
                        cur.chats.map { ch ->
                            val matchesChat = (updated.companionChatId != null && ch.id == updated.companionChatId.toString()) ||
                                (ch.peerUserId != null && ch.peerUserId == updated.botUserId) ||
                                matchesBotUsername(ch.username, updated.username)
                            if (matchesChat) {
                                ch.copy(
                                    title = updated.displayName.ifBlank { ch.title },
                                    avatarShape = updated.avatarShape.ifBlank { ch.avatarShape },
                                    avatarColor = updated.avatarColor.ifBlank { ch.avatarColor },
                                    avatarExpression = updated.avatarExpression?.takeIf { it.isNotBlank() } ?: ch.avatarExpression,
                                )
                            } else ch
                        }
                    } else if (effectiveExpr != null) {
                        cur.chats.map { ch ->
                            val matchesChat = ch.peerUserId?.toString() == botId || matchesBotUsername(ch.username, botId)
                            if (matchesChat) ch.copy(avatarExpression = effectiveExpr) else ch
                        }
                    } else cur.chats
                    cur.copy(
                        chats = nextChats,
                        fabushiBots = nextBots,
                        codingAgentBots = nextBots.mapNotNull { it.codingAgent },
                        toastBanner = "智能体配置已更新",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("更新智能体失败：${err.message ?: "无权限或网络异常"}")
                }
            }
        }
    }

    fun getBotProfile(target: String) {
        if (!_state.value.isAuthenticated || target.isBlank()) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.getBotProfile", JSONObject().put("target", target))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                _state.update { it.copy(lastBotProfileJson = resp.toString()) }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("获取机器人资料失败：${err.message}")
                }
            }
        }
    }

    fun botfatherNlCreate(
        prompt: String,
        avatarShape: String? = null,
        avatarColor: String? = null,
        openAfterCreate: Boolean = false,
    ) {
        val clean = prompt.trim()
        if (clean.isBlank()) return
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再使用 BotFather 创建机器人")
            return
        }
        botsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject().put("prompt", clean)
            avatarShape?.let { payload.put("avatarShape", it) }
            avatarColor?.let { payload.put("avatarColor", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.botfatherNlCreate", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val token = resp.optNonNullString("bot_token").ifBlank { resp.optNonNullString("token") }.ifBlank { null }
                val botObj = resp.optJSONObject("bot") ?: resp
                val parsedItem = parseFabushiBotDto(botObj, isFabushi = true)
                val companionChatId = resp.optLong("companion_chat_id").takeIf { it > 0L }
                    ?: botObj.optLong("companion_chat_id").takeIf { it > 0L }
                    ?: parsedItem?.companionChatId
                val botItem = parsedItem?.copy(companionChatId = companionChatId ?: parsedItem.companionChatId)
                _state.update { cur ->
                    cur.copy(
                        fabushiBots = if (botItem != null) listOf(botItem) + cur.fabushiBots.filterNot { it.botUserId == botItem.botUserId } else cur.fabushiBots,
                        lastCreatedBotToken = token,
                        toastBanner = "BotFather 已创建机器人 ${botItem?.displayName.orEmpty()}",
                    )
                }
                refreshServerBots()
                if (openAfterCreate && botItem != null) {
                    openBotChat(botItem)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("BotFather 创建失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun createCodingAgentBot(
        provider: CodingProviderKindUi,
        name: String,
        handle: String,
        workspacePath: String,
        permissionMode: CodingPermissionModeUi,
        useWorktree: Boolean,
    ) {
        val cleanName = name.trim()
        val cleanWorkspace = workspacePath.trim().ifBlank { "~/workspace" }
        if (cleanName.isBlank()) return
        val codingObj = JSONObject()
            .put("provider_kind", provider.wire)
            .put("workspace_path", cleanWorkspace)
            .put("permission_mode", permissionMode.wire)
            .put("use_worktree", useWorktree)
        createFabushiBot(
            displayName = cleanName,
            username = handle,
            description = "${provider.label} · $cleanWorkspace",
            codingAgent = codingObj,
        )
    }

    fun cycleCodingAgentPermission(botId: String, nextMode: CodingPermissionModeUi) {
        val existingCoding = _state.value.codingAgentBots.firstOrNull { it.botId == botId }
            ?: _state.value.fabushiBots.firstOrNull { it.botUserId.toString() == botId }?.codingAgent
        val codingObj = JSONObject()
            .put("permission_mode", nextMode.wire)
        if (existingCoding != null) {
            codingObj
                .put("provider_kind", existingCoding.provider.wire)
                .put("workspace_path", existingCoding.workspacePath)
                .put("use_worktree", existingCoding.useWorktree)
                .put("active_branch", existingCoding.activeBranch)
                .put("total_turns", existingCoding.totalTurns)
            existingCoding.boundNodeId?.takeIf { it.isNotBlank() }?.let { codingObj.put("bound_node_id", it) }
        }
        patchFabushiBot(
            botId = botId,
            codingAgent = codingObj,
        )
    }

    fun probeCodingAgents() {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再探测编程智能体")
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.probeCodingAgents", JSONObject())
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val arr = resp.optJSONArray("probes")
                    ?: resp.optJSONArray("providers")
                    ?: resp.optJSONArray("agents")
                    ?: resp.optJSONArray("value")
                    ?: JSONArray()
                val probes = buildList {
                    for (i in 0 until arr.length()) {
                        val p = arr.optJSONObject(i) ?: continue
                        val wire = p.optNonNullString("provider_kind", p.optNonNullString("provider", ""))
                        val kind = CodingProviderKindUi.entries.firstOrNull { it.wire == wire } ?: continue
                        add(
                            CodingAgentProbeItem(
                                providerKind = kind,
                                installed = p.optBoolean("installed", false),
                                version = p.optNonNullString("version").ifBlank { null },
                                executablePath = p.optNonNullString("executable_path").ifBlank { null },
                            ),
                        )
                    }
                }
                _state.update { it.copy(codingAgentProbes = probes) }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("探测编程智能体失败：${err.message}")
                }
            }
        }
    }

    fun getBotComputer(botId: String) {
        if (!_state.value.isAuthenticated || botId.isBlank()) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = botsEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.getBotComputer", JSONObject().put("botId", botId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val boundNode = resp.optNullableString("bound_node_id")
                _state.update { cur ->
                    if (botsEpoch.get() != capturedEpoch) cur
                    else {
                        val nextMap = if (boundNode != null) cur.botComputerBindings + (botId to boundNode) else cur.botComputerBindings - botId
                        cur.copy(
                            botComputerBindings = nextMap,
                            fabushiBots = cur.fabushiBots.map { b ->
                                if (b.botUserId.toString() == botId || b.agentId == botId) b.copy(boundNodeId = boundNode) else b
                            },
                        )
                    }
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun setBotComputer(botId: String, boundNodeId: String?, clearBoundNode: Boolean = false) {
        if (!_state.value.isAuthenticated || botId.isBlank()) {
            postBanner("请先登录服务器账号后再绑定远程计算节点")
            return
        }
        botsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("botId", botId)
                .put("clearBoundNode", clearBoundNode)
            if (!clearBoundNode && !boundNodeId.isNullOrBlank()) {
                payload.put("boundNodeId", boundNodeId)
            }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.setBotComputer", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val resolved = resp.optNullableString("bound_node_id") ?: if (clearBoundNode) null else boundNodeId
                _state.update { cur ->
                    val nextMap = if (resolved != null) cur.botComputerBindings + (botId to resolved) else cur.botComputerBindings - botId
                    cur.copy(
                        botComputerBindings = nextMap,
                        fabushiBots = cur.fabushiBots.map { b ->
                            if (b.botUserId.toString() == botId || b.agentId == botId) b.copy(boundNodeId = resolved) else b
                        },
                        toastBanner = if (resolved != null) "已绑定计算节点 $resolved" else "已解除计算节点绑定",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("绑定计算节点失败：${err.message}")
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Hermes Studio (Contracts #13, #14, #15, K-F12: Real Fail-Closed RPCs)
    // ------------------------------------------------------------------------

    fun selectHermesTab(tab: HermesStudioTab) {
        _state.update { it.copy(hermesStudio = it.hermesStudio.copy(activeTab = tab)) }
    }

    fun branchHermesSession(sourceId: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("hermes.branchSession", JSONObject().put("sessionId", sourceId))
            }
            result.onSuccess { resp ->
                val newId = resp.optNonNullString("sessionId").ifBlank { "hermes-${UUID.randomUUID().toString().take(6)}" }
                _state.update { cur ->
                    val src = cur.hermesStudio.sessions.firstOrNull { it.id == sourceId }
                    val branched = HermesSessionItem(
                        id = newId,
                        title = resp.optNonNullString("title").ifBlank { "${src?.title ?: "Hermes"} · 分叉" },
                        provider = src?.provider.orEmpty(),
                        model = src?.model.orEmpty(),
                        parentBranchId = sourceId,
                        turnCount = 0,
                        lastOutput = "",
                    )
                    cur.copy(
                        hermesStudio = cur.hermesStudio.copy(
                            sessions = listOf(branched) + cur.hermesStudio.sessions,
                            activeSessionId = branched.id,
                        ),
                        toastBanner = "已分叉新会话",
                    )
                }
            }.onFailure { err ->
                postBanner("分叉会话失败：${err.message}")
            }
        }
    }

    fun runHermesMoaPrompt(prompt: String) {
        val clean = prompt.trim().ifBlank { return }
        viewModelScope.launch {
            val payload = JSONObject().put("prompt", clean).put("moa", true)
            _state.value.hermesStudio.activeSessionId.takeIf { it.isNotBlank() }?.let { payload.put("sessionId", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("hermes.sendTurn", payload)
            }
            result.onSuccess { resp ->
                val output = resp.optNonNullString("reply")
                    .ifBlank { resp.optNonNullString("output") }
                    .ifBlank { resp.optNonNullString("content") }
                _state.update { cur ->
                    val updatedSessions = cur.hermesStudio.sessions.map { s ->
                        if (s.id == cur.hermesStudio.activeSessionId) {
                            s.copy(turnCount = s.turnCount + 1, lastOutput = output)
                        } else s
                    }
                    cur.copy(hermesStudio = cur.hermesStudio.copy(sessions = updatedSessions))
                }
            }.onFailure { err ->
                // K-F12: ZERO fake [MoA 融合结论] fallback!
                postBanner("Hermes 推理失败：${err.message ?: "请先配置 Magpie API Key"}")
            }
        }
    }

    /**
     * Contract #13: hermes.memoryUpdate expects {target: "SOUL.md", content: markdown}.
     */
    fun updateHermesSoul(markdown: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "hermes.memoryUpdate",
                    JSONObject().put("target", "SOUL.md").put("content", markdown),
                )
            }
            result.onSuccess { resp ->
                val persisted = resp.optNonNullString("content", markdown)
                _state.update {
                    it.copy(
                        hermesStudio = it.hermesStudio.copy(soulMarkdown = persisted),
                        toastBanner = "SOUL.md 已持久化保存",
                    )
                }
            }.onFailure { err ->
                postBanner("保存 SOUL.md 失败：${err.message}")
            }
        }
    }

    fun toggleHermesSkill(skillId: String) {
        val target = _state.value.hermesStudio.skills.firstOrNull { it.id == skillId || it.name == skillId }
        if (target == null) {
            postBanner("技能不存在：$skillId")
            return
        }
        val nextEnabled = !target.enabled
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (target.category.equals("toolset", ignoreCase = true)) {
                    hostRequestResult(
                        "hermes.toolsetToggle",
                        JSONObject().put("id", target.id).put("enabled", nextEnabled),
                    )
                } else {
                    val existingBody = hostRequestResult("hermes.skillsList").getOrNull()
                        ?.optJSONArray("skills")
                        ?.let { arr ->
                            (0 until arr.length())
                                .asSequence()
                                .mapNotNull { arr.optJSONObject(it) }
                                .firstOrNull { it.optNonNullString("name") == target.name }
                                ?.optNonNullString("bodyMarkdown")
                        }
                        .orEmpty()
                        .ifBlank { "# ${target.name}\n\n${target.description.ifBlank { "Hermes skill" }}" }
                    hostRequestResult(
                        "hermes.skillUpsert",
                        JSONObject()
                            .put("name", target.name)
                            .put("description", target.description)
                            .put("bodyMarkdown", existingBody)
                            .put("enabled", nextEnabled),
                    )
                }
            }
            result.onSuccess {
                _state.update { cur ->
                    val skills = cur.hermesStudio.skills.map {
                        if (it.id == target.id) it.copy(enabled = nextEnabled) else it
                    }
                    cur.copy(hermesStudio = cur.hermesStudio.copy(skills = skills))
                }
            }.onFailure { err ->
                postBanner("切换技能失败：${err.message}")
            }
        }
    }

    /**
     * Contract #14: hermes.runSlashCommand expects {input: clean}. Zero fake uname / exit 0 · 14ms!
     */
    fun executeHermesTerminal(cmd: String) {
        val clean = cmd.trim().ifBlank { return }
        viewModelScope.launch {
            val payload = JSONObject().put("input", clean)
            _state.value.hermesStudio.activeSessionId.takeIf { it.isNotBlank() }?.let { payload.put("sessionId", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("hermes.runSlashCommand", payload)
            }
            result.onSuccess { resp ->
                val out = resp.optNonNullString("summary").ifBlank { resp.toString() }
                _state.update { cur ->
                    cur.copy(hermesStudio = cur.hermesStudio.copy(terminalLines = (cur.hermesStudio.terminalLines + "$ $clean" + out).takeLast(24)))
                }
            }.onFailure { err ->
                val errLine = "error: ${err.message ?: "命令执行失败"}"
                _state.update { cur ->
                    cur.copy(
                        hermesStudio = cur.hermesStudio.copy(terminalLines = (cur.hermesStudio.terminalLines + "$ $clean" + errLine).takeLast(24)),
                        toastBanner = errLine,
                    )
                }
            }
        }
    }

    fun addHermesCronJob(title: String, expr: String, prompt: String) {
        val cleanTitle = title.trim()
        val cleanExpr = expr.trim()
        val cleanPrompt = prompt.trim().ifBlank { cleanTitle }
        if (cleanExpr.isBlank() || cleanPrompt.isBlank()) return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "hermes.cronUpsert",
                    JSONObject()
                        .put("schedule", cleanExpr)
                        .put("prompt", cleanPrompt),
                )
            }
            result.onSuccess { resp ->
                val id = resp.optNonNullString("jobId").ifBlank { "cron-${UUID.randomUUID().toString().take(6)}" }
                val job = HermesCronItem(
                    id = id,
                    title = cleanTitle.ifBlank { cleanPrompt.take(40) },
                    scheduleExpr = resp.optNonNullString("schedule").ifBlank { cleanExpr },
                    prompt = resp.optNonNullString("prompt").ifBlank { cleanPrompt },
                    enabled = true,
                    lastRunStatus = "",
                )
                _state.update { cur -> cur.copy(hermesStudio = cur.hermesStudio.copy(cronJobs = listOf(job) + cur.hermesStudio.cronJobs)) }
            }.onFailure { err ->
                postBanner("创建定时任务失败：${err.message}")
            }
        }
    }

    fun advanceKanbanCard(cardId: String) {
        val card = _state.value.hermesStudio.kanbanCards.firstOrNull { it.id == cardId } ?: return
        val nextCols = KanbanColumn.entries
        val nextCol = nextCols[(card.column.ordinal + 1) % nextCols.size]
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "hermes.kanbanMove",
                    JSONObject().put("cardId", cardId).put("columnId", nextCol.toRustColumnId()),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    val cards = cur.hermesStudio.kanbanCards.map { if (it.id == cardId) it.copy(column = nextCol) else it }
                    cur.copy(hermesStudio = cur.hermesStudio.copy(kanbanCards = cards))
                }
            }.onFailure { err ->
                postBanner("更新看板卡片失败：${err.message}")
            }
        }
    }

    /**
     * Contract #15: hermes.approvalsDecide expects {approvalId, decision: "approved"|"denied"}.
     */
    fun decideHermesApproval(approvalId: String, approved: Boolean) {
        val decision = if (approved) "approved" else "denied"
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "hermes.approvalsDecide",
                    JSONObject().put("approvalId", approvalId).put("decision", decision),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    val items = cur.hermesStudio.approvals.map {
                        if (it.id == approvalId) it.copy(status = decision) else it
                    }
                    val routineApprovals = cur.routinesTasks.approvals.map {
                        if (it.id == approvalId) it.copy(status = decision) else it
                    }
                    cur.copy(
                        hermesStudio = cur.hermesStudio.copy(approvals = items),
                        routinesTasks = cur.routinesTasks.copy(approvals = routineApprovals),
                    )
                }
                billingCommunityController.refreshOrcaInbox()
            }.onFailure { err ->
                postBanner("审批决策失败：${err.message}")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Magpie Gateway (Contracts #2, #3, K-F11: Real Key Persistence + Keystore Sync)
    // ------------------------------------------------------------------------

    fun setMagpieStrategy(strategy: MagpieRoutingStrategy) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("magpie.setStrategy", JSONObject().put("strategy", strategy.wire))
            }
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        magpieGateway = cur.magpieGateway.copy(
                            strategy = strategy,
                            lastRouteExplanation = "${strategy.label} 已激活 → ${strategy.subtitle}",
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("切换路由策略失败：${err.message}")
            }
        }
    }

    fun configureMagpieProvider(presetId: String, apiKeyInput: String, baseUrl: String? = null) {
        val cleanKey = apiKeyInput.trim()
        if (cleanKey.isBlank()) {
            postBanner("API Key 不能为空")
            return
        }
        viewModelScope.launch {
            val payload = JSONObject()
                .put("presetId", presetId)
                .put("apiKey", cleanKey)
                .put("enabled", true)
            baseUrl?.trim()?.takeIf { it.isNotBlank() }?.let { payload.put("baseUrl", it) }

            val upsertResult = withContext(Dispatchers.IO) {
                hostRequestResult("magpie.upsertProvider", payload)
            }
            upsertResult.onSuccess {
                val providersResp = withContext(Dispatchers.IO) {
                    hostRequestResult("magpie.providers").getOrNull()
                }
                val presetMeta = _state.value.magpieGateway.presets.firstOrNull { it.id == presetId }
                if (presetMeta != null) {
                    mikaBridge?.syncMagpieProviderKey(
                        presetId = presetMeta.id,
                        displayName = presetMeta.name,
                        protocol = presetMeta.protocol,
                        baseUrl = baseUrl?.trim()?.ifBlank { null } ?: presetMeta.defaultBaseUrl,
                        defaultModel = presetMeta.flagshipModel,
                        apiKey = cleanKey,
                    )
                    refreshMikaSnapshot()
                }
                _state.update { cur ->
                    val nextMagpie = if (providersResp != null) {
                        applyMagpieProvidersResponse(cur.magpieGateway, providersResp)
                    } else {
                        cur.magpieGateway.copy(
                            liveReady = true,
                            presets = cur.magpieGateway.presets.map { if (it.id == presetId) it.copy(configured = true, healthy = true) else it },
                        )
                    }
                    val nextCur = cur.copy(
                        magpieGateway = nextMagpie,
                        toastBanner = "已保存 $presetId 密钥并同步至本机安全存储",
                    )
                    nextCur.copy(availableModels = computeAvailableModels(nextCur))
                }
            }.onFailure { err ->
                postBanner("保存 $presetId 密钥失败：${err.message ?: "未知错误"}")
            }
        }
    }

    /**
     * Contract #3: magpie.importUri ({uri}) & magpie.importEnv ({envText}).
     */
    fun importMagpieEnvOrUri(rawText: String) {
        val clean = rawText.trim()
        if (clean.isBlank()) return
        val isUri = !clean.contains("\n") && Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(clean)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (isUri) {
                    hostRequestResult("magpie.importUri", JSONObject().put("uri", clean))
                } else {
                    hostRequestResult("magpie.importEnv", JSONObject().put("envText", clean))
                }
            }
            result.onSuccess { resp ->
                val providersResp = withContext(Dispatchers.IO) {
                    hostRequestResult("magpie.providers").getOrNull()
                }
                val importedCount = resp.optInt("importedCount", if (resp.has("imported")) 1 else 0)
                _state.update { cur ->
                    val nextMagpie = if (providersResp != null) {
                        applyMagpieProvidersResponse(cur.magpieGateway, providersResp)
                    } else cur.magpieGateway
                    cur.copy(
                        magpieGateway = nextMagpie,
                        toastBanner = "已导入 $importedCount 个供应商通道",
                    )
                }
            }.onFailure { err ->
                postBanner("导入供应商配置失败：${err.message ?: "格式无效"}")
            }
        }
    }

    fun testMagpiePiiMask(sampleText: String) {
        val (masked, count) = MagpiePresetCatalog.maskSecretsAndPii(sampleText)
        _state.update { cur ->
            cur.copy(
                magpieGateway = cur.magpieGateway.copy(
                    lastMaskedPreview = masked,
                    piiRedactedCount = cur.magpieGateway.piiRedactedCount + count,
                ),
            )
        }
    }

    fun syncModelsDevCatalog() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("magpie.discoverModels", JSONObject().put("subscriptionKind", "google-vertex"))
            }
            result.onSuccess { res ->
                val models = buildList {
                    val arr = res.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optNonNullString(i).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                // K-F11: ZERO fictional model fallback ("gemini-3.8-flash" / "gpt-6.1-sol")!
                _state.update { cur ->
                    cur.copy(
                        magpieGateway = cur.magpieGateway.copy(
                            discoveredModels = models,
                            modelsDevStatusLabel = if (models.isNotEmpty()) {
                                "已同步 ${models.size} 个上游模型 (${nowTimeLabel()})"
                            } else {
                                "未发现可用上游模型（请先配置有效 Provider API Key）"
                            },
                        ),
                        toastBanner = if (models.isNotEmpty()) "已刷新模型目录 (${models.size} 个)" else "未拉取到上游模型",
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        magpieGateway = cur.magpieGateway.copy(
                            modelsDevStatusLabel = "模型目录同步失败：${err.message ?: "请检查网络与 API Key"}",
                        ),
                        toastBanner = "同步模型目录失败：${err.message}",
                    )
                }
            }
        }
    }

    fun scanLocalSubscriptions() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("magpie.discoverSyncableSubscriptions", JSONObject().put("targetIsRemote", true))
            }
            result.onSuccess { res ->
                val count = res.optInt("total", 0)
                _state.update { cur ->
                    cur.copy(
                        magpieGateway = cur.magpieGateway.copy(
                            localSubscriptionsSummary = "最近扫描 (${nowTimeLabel()})：发现 $count 个可同步本地订阅通道",
                        ),
                        toastBanner = "本地订阅扫描完成：发现 $count 个可同步通道",
                    )
                }
            }.onFailure { err ->
                postBanner("扫描本地订阅失败：${err.message}")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Real Remote Control: Computers, UU-Remote Assist, Sessions & OAuth 2.1 MCP Grants (F11)
    // ------------------------------------------------------------------------

    fun refreshComputers() {
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = computersEpoch.get()
        viewModelScope.launch {
            val (localResp, serverResp) = withContext(Dispatchers.IO) {
                val local = hostRequestResult("computer.listNodes").getOrNull()
                val srv = if (_state.value.isAuthenticated) {
                    hostRequestResult("telegram.server.listComputers")
                } else null
                local to srv
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            if (serverResp != null && isUnauthorizedError(serverResp.exceptionOrNull())) {
                handleUnauthorizedSession(serverResp.exceptionOrNull()?.message ?: "HTTP 401", capturedGen)
                return@launch
            }
            val serverNodes = serverResp?.getOrNull()?.let(::parseServerComputers)
            val mikaAvailable = mikaBridge?.currentSnapshot()?.available ?: _state.value.mikaSnapshot.available
            val merged = mergeComputerNodes(localResp, serverNodes, mikaAvailable)
            _state.update { cur ->
                if (computersEpoch.get() != capturedEpoch) cur
                else cur.copy(
                    cloudComputer = cur.cloudComputer.copy(
                        nodes = merged,
                        selectedNodeId = cur.cloudComputer.selectedNodeId.takeIf { id -> merged.any { it.id == id } }
                            ?: merged.firstOrNull()?.id.orEmpty(),
                    ),
                )
            }
        }
    }

    fun upsertCloudComputer(
        displayName: String,
        host: String,
        port: Int = 22,
        username: String = "root",
        authMethod: String = "password",
        secret: String? = null,
        nodeId: String? = null,
        verifyConnection: Boolean = false,
    ) {
        if (host.isBlank()) {
            postBanner("云服务器主机地址不能为空")
            return
        }
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再添加云服务器")
            return
        }
        computersEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("displayName", displayName.trim().ifBlank { host.trim() })
                .put("host", host.trim())
                .put("port", port)
                .put("username", username.trim())
                .put("authMethod", authMethod)
                .put("verifyConnection", verifyConnection)
            nodeId?.takeIf { it.isNotBlank() }?.let { payload.put("nodeId", it) }
            secret?.takeIf { it.isNotBlank() }?.let { payload.put("secret", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.upsertCloudComputer", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val nodeObj = resp.optJSONObject("computer") ?: resp
                val parsed = parseServerComputerObject(nodeObj)
                if (parsed != null) {
                    _state.update { cur ->
                        val nextNodes = cur.cloudComputer.nodes.filterNot { it.id == parsed.id } + parsed
                        cur.copy(
                            cloudComputer = cur.cloudComputer.copy(nodes = nextNodes, selectedNodeId = parsed.id),
                            toastBanner = "已保存远程节点「${parsed.name}」",
                        )
                    }
                } else {
                    refreshComputers()
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("保存云服务器失败：${err.message}")
                }
            }
        }
    }

    fun patchComputerPolicy(nodeId: String, runPolicy: String? = null, displayName: String? = null) {
        if (!_state.value.isAuthenticated || nodeId.isBlank()) return
        computersEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject().put("nodeId", nodeId)
            runPolicy?.let { payload.put("runPolicy", it) }
            displayName?.let { payload.put("displayName", it) }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.patchComputerPolicy", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val nodeObj = resp.optJSONObject("computer") ?: resp
                val parsed = parseServerComputerObject(nodeObj)
                _state.update { cur ->
                    val nextNodes = cur.cloudComputer.nodes.map { n ->
                        if (n.id == nodeId) {
                            parsed ?: n.copy(runPolicy = runPolicy ?: n.runPolicy, name = displayName ?: n.name)
                        } else n
                    }
                    cur.copy(cloudComputer = cur.cloudComputer.copy(nodes = nextNodes), toastBanner = "节点执行策略已更新")
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("更新节点策略失败：${err.message}")
                }
            }
        }
    }

    fun deleteComputer(nodeId: String) {
        if (!_state.value.isAuthenticated || nodeId.isBlank()) return
        val capturedGen = generationFence.currentGeneration
        computersEpoch.incrementAndGet()
        var removedNode: ComputerNodeItem? = null
        _state.update { cur ->
            removedNode = cur.cloudComputer.nodes.firstOrNull { it.id == nodeId }
            val filtered = cur.cloudComputer.nodes.filterNot { it.id == nodeId }
            cur.copy(
                cloudComputer = cur.cloudComputer.copy(
                    nodes = filtered,
                    selectedNodeId = if (cur.cloudComputer.selectedNodeId == nodeId) filtered.firstOrNull()?.id.orEmpty() else cur.cloudComputer.selectedNodeId,
                ),
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.deleteComputer", JSONObject().put("nodeId", nodeId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                postBanner("已删除远程节点")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val restore = removedNode
                    _state.update { cur ->
                        val nextNodes = if (restore != null && cur.cloudComputer.nodes.none { it.id == restore.id }) {
                            cur.cloudComputer.nodes + restore
                        } else cur.cloudComputer.nodes
                        cur.copy(cloudComputer = cur.cloudComputer.copy(nodes = nextNodes), toastBanner = "删除节点失败：${err.message}")
                    }
                }
            }
        }
    }

    fun testComputer(nodeId: String) {
        if (!_state.value.isAuthenticated || nodeId.isBlank()) {
            postBanner("请先登录服务器账号后再测试远程节点")
            return
        }
        computersEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.testComputer", JSONObject().put("nodeId", nodeId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val ok = resp.optBoolean("ok", false)
                val stdout = resp.optNonNullString("stdout", "")
                val stderr = resp.optNonNullString("stderr", "")
                val outputText = buildString {
                    append("[$nodeId] test -> ${if (ok) "OK" else "FAILED"}")
                    if (stdout.isNotBlank()) append("\n$stdout")
                    if (stderr.isNotBlank()) append("\nstderr: $stderr")
                }
                _state.update { cur ->
                    val nextNodes = cur.cloudComputer.nodes.map { n ->
                        if (n.id == nodeId) n.copy(online = ok) else n
                    }
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(nodes = nextNodes, lastOpOutput = outputText),
                        toastBanner = if (ok) "节点连通性测试通过" else "节点连通性测试失败：${stderr.ifBlank { "不可达" }}",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    _state.update { cur ->
                        cur.copy(
                            cloudComputer = cur.cloudComputer.copy(lastOpOutput = "[$nodeId] test error: ${err.message}"),
                            toastBanner = "测试连接失败：${err.message}",
                        )
                    }
                }
            }
        }
    }

    fun selectComputerNode(nodeId: String) {
        _state.update { it.copy(cloudComputer = it.cloudComputer.copy(selectedNodeId = nodeId)) }
    }

    fun acquireCuaLease(nodeId: String) {
        if (nodeId.isBlank()) return
        computersEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("computer.leaseAcquire", JSONObject().put("nodeId", nodeId))
            }
            result.onSuccess { resp ->
                val holder = resp.optNonNullString("leaseHolder").ifBlank { resp.optNonNullString("holder", "android-operator") }
                val gen = resp.optLong("generation", resp.optLong("leaseGeneration", 1L))
                _state.update { cur ->
                    val nodes = cur.cloudComputer.nodes.map {
                        if (it.id == nodeId) it.copy(leaseOwner = holder, leaseGeneration = gen, humanTakeoverActive = false) else it
                    }
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(
                            nodes = nodes,
                            lastOpOutput = "已获取节点 $nodeId 租约 (holder=$holder, gen=$gen)",
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("获取 CUA 租约失败：${err.message}")
            }
        }
    }

    fun emergencyHumanTakeover(nodeId: String) {
        computersEpoch.incrementAndGet()
        mikaBridge?.stopActiveTask()
        clearMikaUnifiedTask(null)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("computer.leaseTakeover", JSONObject().put("nodeId", nodeId))
            }
            result.onSuccess {
                _state.update { cur ->
                    val nodes = cur.cloudComputer.nodes.map {
                        if (it.id == nodeId) it.copy(leaseOwner = null, humanTakeoverActive = true) else it
                    }
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(
                            nodes = nodes,
                            lastOpOutput = "🚨 已执行紧急人工接管：节点 $nodeId 租约已吊销",
                        ),
                        toastBanner = "🚨 已执行紧急人工接管",
                    )
                }
            }.onFailure { err ->
                postBanner("人工接管失败：${err.message}")
            }
        }
    }

    /**
     * Contract #17:
     * - `local-android-mika`: executes via real Mika `AndroidSandbox` (fails closed if not ready)
     * - Cloud / server nodes: dispatches real `telegram.server.execComputer` with tagged `RemoteComputerOp`
     * Zero fake "→ 执行完成 (0)" fallback!
     */
    fun executeComputerOp(command: String) {
        val clean = command.trim().ifBlank { return }
        val nodeId = _state.value.cloudComputer.selectedNodeId
        if (nodeId.isBlank()) {
            postBanner("请先选择一个计算节点")
            return
        }
        if (nodeId == "local-android-mika") {
            viewModelScope.launch {
                val bridge = mikaBridge
                if (bridge == null) {
                    val msg = "[$nodeId] LOCAL_SANDBOX_NOT_READY: Mika 本机沙箱未连接"
                    _state.update { cur -> cur.copy(cloudComputer = cur.cloudComputer.copy(lastOpOutput = msg), toastBanner = msg) }
                    return@launch
                }
                val res = withContext(Dispatchers.IO) { bridge.executeLocalSandboxCommand(clean) }
                res.onSuccess { out ->
                    _state.update { cur ->
                        cur.copy(cloudComputer = cur.cloudComputer.copy(lastOpOutput = "[$nodeId] $ $clean\n$out"))
                    }
                }.onFailure { err ->
                    val errText = "[$nodeId] $ $clean\nerror: ${err.message ?: "执行失败"}"
                    _state.update { cur ->
                        cur.copy(cloudComputer = cur.cloudComputer.copy(lastOpOutput = errText), toastBanner = "本机执行失败：${err.message}")
                    }
                }
            }
            return
        }
        execComputer(
            nodeId = nodeId,
            operation = JSONObject()
                .put("op", "shell_exec")
                .put("command", clean)
                .put("timeout_ms", 15_000),
        )
    }

    fun execComputer(nodeId: String, operation: JSONObject) {
        if (!_state.value.isAuthenticated) {
            val msg = "[$nodeId] SERVER_AUTH_REQUIRED: 请先登录服务器账号"
            _state.update { cur -> cur.copy(cloudComputer = cur.cloudComputer.copy(lastOpOutput = msg), toastBanner = msg) }
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.execComputer",
                    JSONObject()
                        .put("nodeId", nodeId)
                        .put("operation", operation),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val ok = resp.optBoolean("ok", false)
                val exitCode = if (resp.has("exit_code") && !resp.isNull("exit_code")) resp.optInt("exit_code") else null
                val stdout = resp.optNonNullString("stdout", "")
                val stderr = resp.optNonNullString("stderr", "")
                val rendered = buildString {
                    append("[$nodeId] exit=${exitCode ?: if (ok) 0 else -1}")
                    if (stdout.isNotBlank()) append("\n$stdout")
                    if (stderr.isNotBlank()) append("\nstderr: $stderr")
                }
                _state.update { cur ->
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(lastOpOutput = rendered),
                        toastBanner = if (!ok) "远程命令执行失败：${stderr.ifBlank { "exit $exitCode" }}" else cur.toastBanner,
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val errLine = "[$nodeId] error: ${err.message ?: "远程执行失败"}"
                    _state.update { cur ->
                        cur.copy(
                            cloudComputer = cur.cloudComputer.copy(lastOpOutput = errLine),
                            toastBanner = "远程执行失败：${err.message}",
                        )
                    }
                }
            }
        }
    }

    fun advanceGlobalTaskFsm(taskId: String) {
        val task = _state.value.cloudComputer.globalTasks.firstOrNull { it.id == taskId } ?: return
        val states = GlobalTaskFsmState.entries
        val nextState = states[(task.state.ordinal + 1) % states.size]
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "computer.tasks.transition",
                    JSONObject().put("taskId", taskId).put("state", nextState.name.lowercase()),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    val tasks = cur.cloudComputer.globalTasks.map { t ->
                        if (t.id == taskId) t.copy(state = nextState) else t
                    }
                    cur.copy(cloudComputer = cur.cloudComputer.copy(globalTasks = tasks))
                }
            }.onFailure { err ->
                postBanner("更新任务状态失败：${err.message}")
            }
        }
    }

    fun refreshRemoteAssist() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = assistEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.assistInfo")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                if (assistEpoch.get() == capturedEpoch) {
                    applyAssistConfigResponse(resp)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun toggleRemoteAssist(allow: Boolean) {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再配置远程协助")
            return
        }
        assistEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.assistAllow", JSONObject().put("allowAssist", allow))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                applyAssistConfigResponse(resp)
                postBanner(if (allow) "已开启 9 位远程协助接入" else "已关闭远程协助接入")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("更新远程协助开关失败：${err.message}")
                }
            }
        }
    }

    fun resetRemoteAssistCode() {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再重置验证码")
            return
        }
        assistEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.assistResetCode")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                applyAssistConfigResponse(resp)
                postBanner("远程协助临时验证码已重置")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("重置验证码失败：${err.message}")
                }
            }
        }
    }

    fun updateRemoteAssistCode(code: String) {
        val clean = code.trim()
        if (!isValidCustomAssistCode(clean)) {
            postBanner("远程协助验证码需为 8–16 位 ASCII 字母与数字组合（至少包含 1 个字母和 1 个数字）")
            return
        }
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再设置远程协助验证码")
            return
        }
        assistEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.assistSetCode", JSONObject().put("code", clean))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                applyAssistConfigResponse(resp)
                postBanner("自定义远程协助验证码已更新")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("更新验证码失败：${err.message}")
                }
            }
        }
    }

    fun startRemoteAssist(assistId: String, accessCode: String, mode: String = "desktop") {
        val cleanId = assistId.trim()
        val cleanCode = accessCode.trim()
        if (cleanId.isBlank() || cleanCode.isBlank()) {
            postBanner("请输入 9 位协助 ID 与验证码")
            return
        }
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再发起远程协助")
            return
        }
        remoteSessionsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.assistStart",
                    JSONObject()
                        .put("assistId", cleanId)
                        .put("accessCode", cleanCode)
                        .put("requesterPlatform", "android")
                        .put("mode", mode),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val sessionId = resp.optNonNullString("session_id")
                val targetNodeId = resp.optNonNullString("target_node_id")
                _state.update { cur ->
                    val item = RemoteSessionItem(
                        sessionId = sessionId,
                        targetNodeId = targetNodeId,
                        controllerKind = "human_assist",
                        controllerName = "Android",
                        relayMode = mode,
                    )
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(
                            remoteSessions = listOf(item) + cur.cloudComputer.remoteSessions.filterNot { it.sessionId == sessionId },
                            lastOpOutput = "已建立远程协助会话 $sessionId (target=$targetNodeId)",
                        ),
                        toastBanner = "已连接远程协助会话 $sessionId",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("发起远程协助失败：${err.message}")
                }
            }
        }
    }

    private fun applyAssistConfigResponse(resp: JSONObject) {
        _state.update { cur ->
            cur.copy(
                cloudComputer = cur.cloudComputer.copy(
                    assistConfig = RemoteAssistConfigUi(
                        assistId = resp.optNonNullString("assist_id", cur.cloudComputer.assistConfig.assistId),
                        allowAssist = resp.optBoolean("allow_assist", cur.cloudComputer.assistConfig.allowAssist),
                        codeMode = resp.optNonNullString("code_mode", cur.cloudComputer.assistConfig.codeMode),
                        currentCode = resp.optNonNullString("current_code", cur.cloudComputer.assistConfig.currentCode),
                    ),
                ),
            )
        }
    }

    fun refreshRemoteSessions() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = remoteSessionsEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listRemoteSessions")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val parsed = parseRemoteSessions(resp)
                _state.update { cur ->
                    if (remoteSessionsEpoch.get() != capturedEpoch) cur
                    else cur.copy(cloudComputer = cur.cloudComputer.copy(remoteSessions = parsed))
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun disconnectRemoteSession(sessionId: String) {
        if (!_state.value.isAuthenticated || sessionId.isBlank()) return
        val capturedGen = generationFence.currentGeneration
        remoteSessionsEpoch.incrementAndGet()
        var removedSession: RemoteSessionItem? = null
        _state.update { cur ->
            removedSession = cur.cloudComputer.remoteSessions.firstOrNull { it.sessionId == sessionId }
            cur.copy(cloudComputer = cur.cloudComputer.copy(remoteSessions = cur.cloudComputer.remoteSessions.filterNot { it.sessionId == sessionId }))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.disconnectRemoteSession", JSONObject().put("sessionId", sessionId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                postBanner("已断开远程会话 $sessionId")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val restore = removedSession
                    _state.update { cur ->
                        val nextSessions = if (restore != null && cur.cloudComputer.remoteSessions.none { it.sessionId == restore.sessionId }) {
                            cur.cloudComputer.remoteSessions + restore
                        } else cur.cloudComputer.remoteSessions
                        cur.copy(cloudComputer = cur.cloudComputer.copy(remoteSessions = nextSessions), toastBanner = "断开会话失败：${err.message}")
                    }
                }
            }
        }
    }

    fun disconnectAllRemoteSessions() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        remoteSessionsEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.disconnectAllRemoteSessions")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(remoteSessions = emptyList()),
                        toastBanner = "已急停并断开所有远程会话",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("断开全部会话失败：${err.message}")
                }
            }
        }
    }

    fun updateRemoteStreamSettings(settings: RemoteStreamSettingsUi) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "remote.updateStreamSettings",
                    JSONObject()
                        .put("codec", settings.codec)
                        .put("target_fps", settings.targetFps)
                        .put("quality", settings.quality)
                        .put("color_mode", settings.colorMode)
                        .put("hdr", settings.hdr)
                        .put("audio_enabled", settings.audioEnabled)
                        .put("mic_passthrough", settings.micPassthrough)
                        .put("privacy_screen", settings.privacyScreen)
                        .put("display_index", settings.displayIndex),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        cloudComputer = cur.cloudComputer.copy(streamSettings = settings),
                        toastBanner = "远程串流配置已同步 (${settings.codec.uppercase()} · ${settings.targetFps}fps)",
                    )
                }
            }.onFailure { err ->
                postBanner("保存串流配置失败：${err.message}")
            }
        }
    }

    fun refreshMcpGrants() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = mcpGrantsEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listMcpGrants")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val parsed = parseMcpGrants(resp)
                _state.update { cur ->
                    if (mcpGrantsEpoch.get() != capturedEpoch) cur
                    else cur.copy(cloudComputer = cur.cloudComputer.copy(mcpGrants = parsed))
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun issueRemoteMcpGrant(clientName: String) {
        // R-F5 / K-F9: Never mint fake local fam_<uuid> OAuth grants! Fail closed via Rust host.
        val clean = clientName.trim()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("remote.issueMcpGrant", JSONObject().put("clientName", clean))
            }
            result.onFailure { err ->
                postBanner("OAuth 2.1 MCP 授权需通过标准 OAuth 流程完成：${err.message ?: "OAUTH_FLOW_REQUIRED"}")
            }
        }
    }

    fun revokeRemoteMcpGrant(familyId: String) {
        if (!_state.value.isAuthenticated || familyId.isBlank()) {
            postBanner("请先登录服务器账号后再撤销 MCP 授权")
            return
        }
        val capturedGen = generationFence.currentGeneration
        mcpGrantsEpoch.incrementAndGet()
        var removedGrant: RemoteMcpGrantItem? = null
        _state.update { cur ->
            removedGrant = cur.cloudComputer.mcpGrants.firstOrNull { it.familyId == familyId }
            cur.copy(cloudComputer = cur.cloudComputer.copy(mcpGrants = cur.cloudComputer.mcpGrants.filterNot { it.familyId == familyId }))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.revokeMcpGrant", JSONObject().put("familyId", familyId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                postBanner("已撤销 Remote MCP 授权 ($familyId)")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val restore = removedGrant
                    _state.update { cur ->
                        val nextGrants = if (restore != null && cur.cloudComputer.mcpGrants.none { it.familyId == restore.familyId }) {
                            cur.cloudComputer.mcpGrants + restore
                        } else cur.cloudComputer.mcpGrants
                        cur.copy(cloudComputer = cur.cloudComputer.copy(mcpGrants = nextGrants), toastBanner = "撤销 MCP 授权失败：${err.message}")
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // User Vault & MiniApp PiP
    // ------------------------------------------------------------------------

    fun initSplitKeyVault(password: String) {
        if (password.length < 6) {
            postBanner("零知识保险库主口令至少需要 6 位")
            return
        }
        val uid = _state.value.activeAccountId.ifBlank { "local" }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "userVault.initEnvelope",
                    JSONObject().put("userId", uid).put("password", password),
                )
            }
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        userVault = cur.userVault.copy(
                            initialized = true,
                            kdfAlg = "split_key_v2",
                            keyVersion = 2,
                            lastVaultMessage = "Split-Key V2 信封已在 Rust 原生端派生并封装 (Argon2id + ChaCha20-Poly1305)",
                        ),
                        toastBanner = "Split-Key V2 零知识保险库初始化成功",
                    )
                }
            }.onFailure { err ->
                postBanner("初始化保险库失败：${err.message}")
            }
        }
    }

    fun requestDeviceVaultSync() {
        val uid = _state.value.activeAccountId.ifBlank { "local" }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "userVault.requestDeviceSync",
                    JSONObject().put("userId", uid).put("deviceName", "Fabushi Android"),
                )
            }
            result.onSuccess { res ->
                val reqId = res.optNonNullString("requestId")
                val code = res.optNonNullString("verificationCode")
                val localOnly = res.optBoolean("localOnly", true) || !res.optBoolean("remoteSynced", false)
                val isZh = !isEnglishLanguage(_state.value.uiLanguage)
                val honestStatus = if (localOnly) {
                    if (isZh) "仅本地 SQLite 暂存 · 服务端跨设备同步暂未启用 (local_sqlite_only)"
                    else "Local SQLite only · remote sync unavailable (local_sqlite_only)"
                } else {
                    res.optNonNullString("status", "pending")
                }
                _state.update { cur ->
                    cur.copy(
                        userVault = cur.userVault.copy(
                            activeSyncRequestId = reqId,
                            activeSyncVerificationCode = code,
                            activeSyncStatus = honestStatus,
                        ),
                        toastBanner = if (localOnly) {
                            if (isZh) "已生成本地设备核验码：$code（仅本地存储，未同步至远端服务器）"
                            else "Generated local verification code: $code (local SQLite only)"
                        } else {
                            "已生成 X25519 设备信任环核验码：$code"
                        },
                    )
                }
            }.onFailure { err ->
                postBanner("发起设备信任环同步失败：${err.message}")
            }
        }
    }

    fun minimizeGlobalDharmaToPip() {
        val summary = "累计供养 ${_state.value.globalDharma.totalGlobalOfferings} 盏 · 功德 ${_state.value.globalDharma.myMeritPoints}"
        viewModelScope.launch(Dispatchers.IO) {
            hostRequestResult(
                "miniapp.webmcp.setControlMode",
                JSONObject()
                    .put("botUsername", "fabushi_bot")
                    .put("shortName", "global_dharma")
                    .put("appTitle", "全球法布施")
                    .put("mode", "user_takeover")
                    .put("statusText", summary)
                    .put("pipMinimized", true),
            )
        }
        _state.update { cur ->
            cur.copy(
                subScreen = TelegramSubScreen.HOME,
                miniAppPip = MiniAppPipSessionUi(
                    active = true,
                    minimized = true,
                    botUsername = "fabushi_bot",
                    shortName = "global_dharma",
                    appTitle = "全球法布施",
                    controlMode = "user_takeover",
                    statusText = summary,
                ),
                toastBanner = "全球法布施已最小化至悬浮 PiP",
            )
        }
    }

    fun restoreMiniAppFromPip() {
        viewModelScope.launch(Dispatchers.IO) {
            hostRequestResult(
                "miniapp.webmcp.setControlMode",
                JSONObject()
                    .put("botUsername", _state.value.miniAppPip.botUsername)
                    .put("shortName", _state.value.miniAppPip.shortName)
                    .put("mode", "user_takeover")
                    .put("pipMinimized", false),
            )
        }
        _state.update { cur ->
            cur.copy(
                subScreen = TelegramSubScreen.GLOBAL_DHARMA,
                miniAppPip = cur.miniAppPip.copy(minimized = false),
            )
        }
    }

    fun dismissMiniAppPip() {
        _state.update { cur -> cur.copy(miniAppPip = MiniAppPipSessionUi()) }
    }

    // ------------------------------------------------------------------------
    // Real gpui_telegram_server Auth, Contacts, Paginated History & WebSocket Engine
    // ------------------------------------------------------------------------

    fun updateDesktopServerEndpoint(url: String) {
        val clean = url.trim().trimEnd('/').ifBlank { DEFAULT_DESKTOP_SERVER_URL }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.configureEndpoint", JSONObject().put("endpoint", clean))
            }
            result.onSuccess {
                prefs.edit().putString("server_endpoint", clean).apply()
                _state.update { it.copy(serverEndpoint = clean, authError = null, toastBanner = "服务器地址已更新：$clean") }
            }.onFailure { err ->
                _state.update { it.copy(authError = err.message ?: "无效服务器地址") }
            }
        }
    }

    fun toggleAuthThemeMode() {
        updateThemeSettings { cur ->
            val nextPreset = if (cur.isDarkEffective) TelegramThemePreset.APPLE_DAY else TelegramThemePreset.APPLE_NIGHT
            cur.copy(preset = nextPreset)
        }
    }

    fun toggleAuthLanguage() {
        val nextLang = if (isEnglishLanguage(_state.value.uiLanguage)) "zh-CN" else "en-US"
        updateLanguageAndTranslate(
            language = nextLang,
            showTranslateButton = _state.value.showTranslateButton,
            autoTranslate = _state.value.autoTranslateChannels,
        )
    }

    private fun formatFriendlyAuthError(raw: String?, fallbackZh: String, fallbackEn: String): String {
        val english = isEnglishLanguage(_state.value.uiLanguage)
        val msg = raw?.trim().orEmpty()
        if (msg.isBlank()) return if (english) fallbackEn else fallbackZh
        return when {
            msg.contains("HTTP 401") || msg.contains("invalid_credentials", ignoreCase = true) ->
                if (english) "Invalid username or password (401)" else "用户名或密码不正确，请检查后重试"
            msg.contains("HTTP 409") || msg.contains("user_already_exists", ignoreCase = true) ->
                if (english) "This username or email is already registered (409)" else "该用户名或邮箱已被注册，请直接登录"
            msg.contains("SERVER_UNREACHABLE") ->
                if (english) "Cannot reach server. Please check network or server URL." else "无法连接服务器，请检查网络或服务器地址"
            else -> msg
        }
    }

    fun loginWithPassword(username: String, password: String) {
        // H1: Advance generationFence BEFORE writing new credentials so stale in-flight 401s cannot wipe the new token
        generationFence.advance()
        alipayAutoPollJob?.cancel()
        val ep = _state.value.serverEndpoint
        _state.update {
            it.copy(
                isAuthenticating = true,
                authError = null,
                pendingTwoFactorChallengeToken = null,
                pendingTwoFactorHint = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.login",
                    JSONObject()
                        .put("endpoint", ep)
                        .put("username", username)
                        .put("password", password)
                        .put("deviceName", "Fabushi Android (${Build.MODEL ?: "Android"})"),
                )
            }
            result.onSuccess { resp ->
                if (resp.optBoolean("requires_2fa", false)) {
                    val chal = resp.optNonNullString("challenge_token")
                    val hint = resp.optNullableString("hint")
                    _state.update {
                        it.copy(
                            isAuthenticating = false,
                            isAuthenticated = false,
                            pendingTwoFactorChallengeToken = chal.ifBlank { null },
                            pendingTwoFactorHint = hint,
                            authError = null,
                        )
                    }
                    return@onSuccess
                }
                generationFence.advance()
                clearInFlightGuards()
                chatPtsMap.clear()
                prefs.edit().putBoolean("offline_local_mode", false).apply()
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = true,
                        offlineLocalMode = false,
                        pendingTwoFactorChallengeToken = null,
                        pendingTwoFactorHint = null,
                        authError = null,
                        toastBanner = "已登录 ${resp.optNonNullString("username", username)}",
                    )
                }
                refreshAllFromHost()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = false,
                        authError = formatFriendlyAuthError(
                            err.message,
                            "登录失败，请检查服务器地址与账号密码",
                            "Sign in failed. Please check server URL and credentials.",
                        ),
                    )
                }
            }
        }
    }

    fun submitTwoFactorCloudPassword(cloudPassword: String) {
        val challengeToken = _state.value.pendingTwoFactorChallengeToken?.takeIf { it.isNotBlank() } ?: return
        if (cloudPassword.isBlank()) return
        generationFence.advance()
        val ep = _state.value.serverEndpoint
        _state.update { it.copy(isAuthenticating = true, authError = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.verifyTwoFactor",
                    JSONObject()
                        .put("endpoint", ep)
                        .put("challengeToken", challengeToken)
                        .put("cloudPassword", cloudPassword)
                        .put("deviceName", "Fabushi Android (${Build.MODEL ?: "Android"})"),
                )
            }
            result.onSuccess { resp ->
                generationFence.advance()
                clearInFlightGuards()
                chatPtsMap.clear()
                prefs.edit().putBoolean("offline_local_mode", false).apply()
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = true,
                        offlineLocalMode = false,
                        pendingTwoFactorChallengeToken = null,
                        pendingTwoFactorHint = null,
                        authError = null,
                        toastBanner = "两步验证通过，已登录 ${resp.optNonNullString("username")}",
                    )
                }
                refreshAllFromHost()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = false,
                        authError = formatFriendlyAuthError(
                            err.message,
                            "两步验证密码不正确，请重试",
                            "Incorrect two-factor cloud password.",
                        ),
                    )
                }
            }
        }
    }

    fun cancelTwoFactorChallenge() {
        _state.update {
            it.copy(
                pendingTwoFactorChallengeToken = null,
                pendingTwoFactorHint = null,
                authError = null,
                isAuthenticating = false,
            )
        }
    }

    fun registerWithPassword(username: String, password: String, firstName: String) {
        generationFence.advance()
        alipayAutoPollJob?.cancel()
        val ep = _state.value.serverEndpoint
        _state.update {
            it.copy(
                isAuthenticating = true,
                authError = null,
                pendingTwoFactorChallengeToken = null,
                pendingTwoFactorHint = null,
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.register",
                    JSONObject()
                        .put("endpoint", ep)
                        .put("username", username)
                        .put("password", password)
                        .put("firstName", firstName.ifBlank { username })
                        .put("deviceName", "Fabushi Android (${Build.MODEL ?: "Android"})"),
                )
            }
            result.onSuccess {
                generationFence.advance()
                clearInFlightGuards()
                chatPtsMap.clear()
                prefs.edit().putBoolean("offline_local_mode", false).apply()
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = true,
                        offlineLocalMode = false,
                        authError = null,
                        toastBanner = "注册并登录成功",
                    )
                }
                refreshAllFromHost()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = false,
                        authError = formatFriendlyAuthError(
                            err.message,
                            "注册失败，请检查服务器响应",
                            "Registration failed.",
                        ),
                    )
                }
            }
        }
    }

    fun sendEmailVerificationCode(email: String) {
        val ep = _state.value.serverEndpoint
        _state.update { it.copy(isAuthenticating = true, authError = null, emailCodeSentNotice = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.sendEmailCode",
                    JSONObject().put("endpoint", ep).put("email", email),
                )
            }
            result.onSuccess { resp ->
                val debugCode = resp.optNullableString("debug_code")
                val notice = if (debugCode != null) "验证码已发送（调试码：$debugCode）" else "验证码已发送至 $email"
                _state.update { it.copy(isAuthenticating = false, emailCodeSentNotice = notice) }
            }.onFailure { err ->
                _state.update { it.copy(isAuthenticating = false, authError = err.message ?: "发送验证码失败") }
            }
        }
    }

    fun registerWithEmail(email: String, code: String, username: String, password: String, firstName: String) {
        generationFence.advance()
        alipayAutoPollJob?.cancel()
        val ep = _state.value.serverEndpoint
        _state.update { it.copy(isAuthenticating = true, authError = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.registerEmail",
                    JSONObject()
                        .put("endpoint", ep)
                        .put("email", email)
                        .put("code", code)
                        .put("username", username)
                        .put("password", password)
                        .put("firstName", firstName.ifBlank { username })
                        .put("deviceName", "Fabushi Android (${Build.MODEL ?: "Android"})"),
                )
            }
            result.onSuccess {
                generationFence.advance()
                clearInFlightGuards()
                chatPtsMap.clear()
                prefs.edit().putBoolean("offline_local_mode", false).apply()
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        isAuthenticated = true,
                        offlineLocalMode = false,
                        authError = null,
                        toastBanner = "邮箱注册并登录成功",
                    )
                }
                refreshAllFromHost()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        authError = formatFriendlyAuthError(err.message, "邮箱注册失败", "Email registration failed."),
                    )
                }
            }
        }
    }

    fun startAlipayLogin() {
        alipayAutoPollJob?.cancel()
        val ep = _state.value.serverEndpoint
        _state.update { it.copy(isAuthenticating = true, authError = null, alipayStatusText = "正在向服务器请求支付宝授权…") }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.alipayStart", JSONObject().put("endpoint", ep))
            }
            result.onSuccess { resp ->
                val attemptId = resp.optNonNullString("attempt_id")
                val loginUrl = resp.optNonNullString("login_url")
                    .ifBlank { resp.optNonNullString("auth_url") }
                    .ifBlank { resp.optNonNullString("qr_payload") }
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        alipayAttemptId = attemptId,
                        alipayLoginUrl = loginUrl,
                        alipayStatusText = "请使用支付宝扫码或点击链接授权（自动检测状态中…）",
                    )
                }
                if (attemptId.isNotBlank()) {
                    startAlipayAutoPolling(attemptId)
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        authError = formatFriendlyAuthError(err.message, "无法发起支付宝登录", "Unable to start Alipay login."),
                    )
                }
            }
        }
    }

    private fun startAlipayAutoPolling(attemptId: String) {
        alipayAutoPollJob?.cancel()
        alipayAutoPollJob = viewModelScope.launch {
            while (isActive) {
                delay(2500L)
                val cur = _state.value
                if (cur.isAuthenticated || cur.alipayAttemptId != attemptId) break
                pollAlipayLogin(silent = true)
            }
        }
    }

    fun pollAlipayLogin(silent: Boolean = false) {
        val attemptId = _state.value.alipayAttemptId ?: return
        if (!silent) {
            generationFence.advance()
        }
        val ep = _state.value.serverEndpoint
        if (!silent) {
            _state.update { it.copy(isAuthenticating = true, authError = null) }
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.alipayPoll",
                    JSONObject().put("endpoint", ep).put("attemptId", attemptId),
                )
            }
            result.onSuccess { resp ->
                val status = resp.optNonNullString("status")
                when (status.lowercase()) {
                    "complete", "completed" -> {
                        alipayAutoPollJob?.cancel()
                        generationFence.advance()
                        clearInFlightGuards()
                        chatPtsMap.clear()
                        prefs.edit().putBoolean("offline_local_mode", false).apply()
                        _state.update {
                            it.copy(
                                isAuthenticating = false,
                                isAuthenticated = true,
                                offlineLocalMode = false,
                                alipayAttemptId = null,
                                alipayStatusText = "支付宝登录成功",
                            )
                        }
                        refreshAllFromHost()
                    }
                    "expired", "cancelled", "failed" -> {
                        alipayAutoPollJob?.cancel()
                        _state.update {
                            it.copy(
                                isAuthenticating = false,
                                alipayAttemptId = null,
                                alipayStatusText = "授权已失效 ($status)，请重新发起",
                                authError = "支付宝授权已过期 ($status)",
                            )
                        }
                    }
                    else -> {
                        _state.update {
                            it.copy(
                                isAuthenticating = false,
                                alipayStatusText = "等待支付宝确认中 ($status)…",
                            )
                        }
                    }
                }
            }.onFailure { err ->
                alipayAutoPollJob?.cancel()
                _state.update {
                    it.copy(
                        isAuthenticating = false,
                        alipayAttemptId = null,
                        authError = err.message ?: "轮询支付宝状态失败",
                    )
                }
            }
        }
    }

    fun enterOfflineLocalMode() {
        alipayAutoPollJob?.cancel()
        prefs.edit().putBoolean("offline_local_mode", true).apply()
        _state.update { cur ->
            applyAutoWhatsNewIfEligible(
                cur.copy(
                    offlineLocalMode = true,
                    authError = null,
                    pendingTwoFactorChallengeToken = null,
                    pendingTwoFactorHint = null,
                    syncStatusLabel = "信息（本地）",
                ),
            )
        }
    }

    fun signOutToAuthWizard() {
        val prevAccountId = _state.value.activeAccountId
        generationFence.advance()
        searchEpoch.incrementAndGet()
        phase2DeferredJob?.cancel()
        phase2DeferredJob = null
        prefetchTopChatsJob?.cancel()
        prefetchTopChatsJob = null
        alipayAutoPollJob?.cancel()
        alipayAutoPollJob = null
        marketplaceOAuthPollJob?.cancel()
        marketplaceOAuthPollJob = null
        typingTimeoutJobs.values.forEach { it.cancel() }
        typingTimeoutJobs.clear()
        disconnectServerWebSocket()
        clearInFlightGuards()
        agentResilienceController.onAccountReset()
        mediaVoiceController.onAccountReset()
        billingCommunityController.onAccountReset()
        agentResilienceController.bumpEpochAsync()
        chatPtsMap.clear()
        mikaRunStepTimestamps.clear()
        currentServerUserId = null
        prefs.edit().putBoolean("offline_local_mode", false).apply()
        // Snapshot old token for best-effort async server revocation BEFORE synchronous local SQLite clear (<1ms)
        val oldSession = hostRequestResult("telegram.server.session").getOrNull()
        val oldEndpoint = oldSession?.optNonNullString("endpoint")?.ifBlank { null } ?: _state.value.serverEndpoint
        val oldToken = oldSession?.optNonNullString("token")?.ifBlank { null }
        val oldSessionId = oldSession?.optNullableString("sessionId")
        agentResilienceController.clearAccountLocalCardsAndDraftsSync(prevAccountId)
        hostRequestResult("telegram.server.logout")
        if (oldToken != null) {
            viewModelScope.launch(Dispatchers.IO) {
                val payload = JSONObject()
                    .put("endpoint", oldEndpoint)
                    .put("token", oldToken)
                oldSessionId?.let { payload.put("sessionId", it) }
                hostRequestResult("telegram.server.remoteLogout", payload)
            }
        }
        _state.update {
            buildCleanInitialState().copy(
                serverEndpoint = it.serverEndpoint,
                themeSettings = it.themeSettings,
                uiLanguage = it.uiLanguage,
                showTranslateButton = it.showTranslateButton,
                autoTranslateChannels = it.autoTranslateChannels,
                powerSavingThreshold = it.powerSavingThreshold,
                inAppSoundsEnabled = it.inAppSoundsEnabled,
                passcodeConfigured = it.passcodeConfigured,
                biometricUnlockEnabled = it.biometricUnlockEnabled,
                storageCacheMb = it.storageCacheMb,
                mikaSnapshot = it.mikaSnapshot,
                toastBanner = "已退出当前账号",
            )
        }
    }

    fun refreshContacts() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = contactsEpoch.get()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listContacts")
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val parsed = parseServerContacts(resp)
                _state.update { cur ->
                    if (contactsEpoch.get() != capturedEpoch) cur else cur.copy(serverContacts = parsed)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    fun addContactByUsername(username: String, kind: String = "user") {
        val clean = username.trim().trimStart('@')
        if (clean.isEmpty()) return
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号后再添加联系人")
            return
        }
        contactsEpoch.incrementAndGet()
        chatsEpoch.incrementAndGet()
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("username", clean)
                .put("firstName", clean)
                .put("kind", kind)
            if (kind.equals("bot", ignoreCase = true)) {
                payload.put("isBot", true)
            }
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.addContact", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val chatObj = resp.optJSONObject("chat")
                val chatId = resp.optLong("chat_id").takeIf { it > 0L }?.toString()
                    ?: chatObj?.optLong("id")?.takeIf { it > 0L }?.toString()
                val resolvedTitle = chatObj?.optNonNullString("title")?.ifBlank { null }
                    ?: resp.optNonNullString("first_name").ifBlank { null }
                    ?: clean
                val isBotPeer = kind.equals("bot", ignoreCase = true) ||
                    chatObj?.optBoolean("is_bot", false) == true ||
                    resp.optBoolean("is_bot", false)
                val peerUid = chatObj?.optLong("peer_user_id")?.takeIf { it > 0L }
                    ?: resp.optLong("user_id").takeIf { it > 0L }
                if (chatId != null) {
                    openChat(
                        chatId = chatId,
                        provisionalTitle = resolvedTitle,
                        provisionalUsername = clean,
                        provisionalIsBot = isBotPeer,
                        provisionalPeerUserId = peerUid,
                    )
                } else {
                    postBanner("已添加 @$clean")
                }
                refreshAllFromHost()
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    // E2E-T2-B6: 404 rolls back completely with zero ghost contact
                    postBanner("添加联系人失败：${err.message ?: "未找到用户 @$clean"}")
                }
            }
        }
    }

    fun deleteContact(userId: String) {
        if (!_state.value.isAuthenticated || userId.isBlank()) return
        val capturedGen = generationFence.currentGeneration
        contactsEpoch.incrementAndGet()
        var removedContact: ServerContactItem? = null
        _state.update { cur ->
            removedContact = cur.serverContacts.firstOrNull { c -> c.userId.toString() == userId }
            cur.copy(serverContacts = cur.serverContacts.filterNot { c -> c.userId.toString() == userId })
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.deleteContact", JSONObject().put("userId", userId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    val restore = removedContact
                    _state.update { cur ->
                        val nextContacts = if (restore != null && cur.serverContacts.none { it.userId == restore.userId }) {
                            cur.serverContacts + restore
                        } else cur.serverContacts
                        cur.copy(serverContacts = nextContacts, toastBanner = "删除联系人失败：${err.message}")
                    }
                }
            }
        }
    }

    fun loadOlderMessages(chatId: String, limit: Int = 50) {
        val numericId = chatId.toLongOrNull() ?: return
        if (!_state.value.isAuthenticated) return
        val chat = _state.value.chats.firstOrNull { it.id == chatId }
        if (chat != null && !chat.hasMoreHistory) return
        val oldestId = _state.value.messagesByChat[chatId]
            ?.mapNotNull { it.id.toLongOrNull() }
            ?.minOrNull()
            ?: return
        fetchServerMessagesForChat(chatId, numericId, beforeId = oldestId, limit = limit)
    }

    private fun fetchServerMessagesForChat(
        chatId: String,
        numericId: Long,
        beforeId: Long? = null,
        limit: Int = 50,
        markReadAfterLoad: Boolean = false,
        trackLoading: Boolean = false,
    ) {
        val capturedGen = generationFence.currentGeneration
        val capturedMsgsEpoch = chatMessagesEpochFor(chatId).get()
        viewModelScope.launch {
            try {
                val params = JSONObject().put("chatId", numericId).put("limit", limit)
                if (beforeId != null) params.put("beforeId", beforeId)
                val myUid = currentServerUserId
                val chatSnapshot = _state.value.chats.firstOrNull { it.id == chatId }
                val readOutboxMaxId = chatSnapshot?.readOutboxMaxId ?: 0L

                val fetched = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.getMessages", params).map { resp ->
                        val arr = resp.optJSONArray("messages")
                        val items: List<TelegramMessageItem>? = if (arr != null) {
                            buildList<TelegramMessageItem> {
                                for (i in 0 until arr.length()) {
                                    val m = arr.optJSONObject(i) ?: continue
                                    val item = parseServerMessageJson(m, chatId, myUid, readOutboxMaxId)
                                    if (item != null) add(item)
                                }
                            }
                        } else null
                        val pts = resp.optLong("current_pts").takeIf { it > 0L } ?: resp.optLong("pts", 0L)
                        val hasMore = resp.optBoolean("has_more", false) && !items.isNullOrEmpty()
                        Triple(items, pts, hasMore)
                    }
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                val (rawParsed, pts, hasMore) = fetched.getOrElse { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    }
                    return@launch
                }
                val parsed = rawParsed ?: return@launch
                if (pts > 0L) chatPtsMap[numericId] = maxOf(chatPtsMap[numericId] ?: 0L, pts)

                // R7 (RC-4): NEVER drop fetched history on chatMessagesEpoch mismatch — merge deterministically!
                _state.update { cur ->
                    if (!generationFence.isCurrent(capturedGen)) return@update cur
                    val existing = cur.messagesByChat[chatId].orEmpty()
                    val existingById = existing.associateBy { it.id }
                    val inFlightPins = inFlightMessagePins[chatId]?.second
                    val curChatSnap = cur.chats.firstOrNull { it.id == chatId }
                    val pinnedIds = inFlightPins ?: curChatSnap?.pinnedMessageIds?.toSet().orEmpty()

                    val protectedParsed = filterActiveDeleteTombstones(chatId, parsed).map { item ->
                        val prev = existingById[item.id]
                        val reactionKey = "$chatId:${item.id}"
                        val protectedReactions = if (inFlightReactions.containsKey(reactionKey)) {
                            prev?.reactions ?: item.reactions
                        } else item.reactions
                        val resolvedPinned = if (inFlightPins != null) {
                            item.id in inFlightPins
                        } else {
                            item.pinned || item.id in pinnedIds
                        }
                        val mergedDelivery = if (prev?.deliveryState == "read" && item.outgoing) "read" else item.deliveryState
                        val mergedRawMd = if (
                            prev != null &&
                            !prev.rawMarkdownText.isNullOrBlank() &&
                            prev.text == item.text &&
                            item.rawMarkdownText == item.text
                        ) prev.rawMarkdownText else item.rawMarkdownText
                        val pollMutEpoch = messagePollMutationEpoch["$chatId:${item.id}"] ?: 0L
                        val resolvedPoll = if (prev?.poll != null && pollMutEpoch > capturedMsgsEpoch) {
                            prev.poll
                        } else {
                            item.poll
                        }
                        item.copy(
                            pinned = resolvedPinned,
                            reactions = protectedReactions,
                            deliveryState = mergedDelivery,
                            rawMarkdownText = mergedRawMd,
                            poll = resolvedPoll,
                        )
                    }

                    val merged = if (beforeId != null) {
                        val serverIds = protectedParsed.map { it.id }.toSet()
                        val keptExisting = existing.filterNot { it.id in serverIds }
                        filterActiveDeleteTombstones(chatId, protectedParsed + keptExisting).sortedWith(
                            compareBy<TelegramMessageItem> { it.timestampMs }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                        )
                    } else {
                        val serverIds = protectedParsed.map { it.id }.toSet()
                        val serverNonces = protectedParsed.mapNotNull { it.clientNonce }.toSet()
                        val serverNumIds = protectedParsed.mapNotNull { it.id.toLongOrNull() }
                        val minServerId = serverNumIds.minOrNull()
                        val maxServerId = serverNumIds.maxOrNull()
                        val epochAdvanced = chatMessagesEpochFor(chatId).get() != capturedMsgsEpoch
                        val keptExisting = existing.filter { prev ->
                            if (prev.id in serverIds) return@filter false
                            if (prev.clientNonce != null && prev.clientNonce in serverNonces) return@filter false
                            if (prev.deliveryState == "sending" || prev.deliveryState == "failed") return@filter true
                            val prevNum = prev.id.toLongOrNull() ?: return@filter true
                            when {
                                maxServerId == null && minServerId == null -> epochAdvanced
                                maxServerId != null && prevNum > maxServerId -> true // Newer WS/sent message during flight
                                limit < 50 && minServerId != null && prevNum < minServerId -> true // Preserve loaded history on lightweight reconcile
                                else -> false
                            }
                        }
                        filterActiveDeleteTombstones(chatId, protectedParsed + keptExisting).sortedWith(
                            compareBy<TelegramMessageItem> { it.timestampMs }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                        )
                    }
                    val updatedChats = cur.chats.map { c ->
                        if (c.id == chatId) {
                            val nextHasMore = if (beforeId != null || limit >= 50) hasMore else c.hasMoreHistory
                            c.copy(hasMoreHistory = nextHasMore)
                        } else c
                    }
                    val newTraces = buildMap<String, TurnTraceWaterfallModel> {
                        putAll(cur.turnTracesByMessage)
                        protectedParsed.forEach { msg -> msg.turnTrace?.let { put(msg.id, it) } }
                    }
                    val newAskBlocks = buildMap<String, AskUiBlockModel> {
                        putAll(cur.askUiBlocksByMessage)
                        protectedParsed.forEach { msg ->
                            msg.askUiBlock?.let { blk ->
                                val existingBlk = cur.askUiBlocksByMessage[msg.id]
                                put(msg.id, if (existingBlk?.status == "submitted") existingBlk else blk)
                            }
                        }
                    }
                    val nextSearch = if (cur.activeChatId == chatId && cur.inChatSearchState.active && cur.inChatSearchState.query.isNotBlank()) {
                        val mIds = agentResilienceController.computeInChatMatches(merged, cur.inChatSearchState.query)
                        cur.inChatSearchState.copy(
                            matchedMessageIds = mIds,
                            activeMatchIndex = cur.inChatSearchState.activeMatchIndex.coerceIn(0, (mIds.size - 1).coerceAtLeast(0)),
                        )
                    } else cur.inChatSearchState
                    cur.copy(
                        messagesByChat = cur.messagesByChat + (chatId to merged),
                        chats = updatedChats,
                        turnTracesByMessage = newTraces,
                        askUiBlocksByMessage = newAskBlocks,
                        inChatSearchState = nextSearch,
                    )
                }
                parsed.lastOrNull { it.planCard != null }?.planCard?.let { plan ->
                    agentResilienceController.upsertChatPlan(chatId, plan)
                }

                if (markReadAfterLoad) {
                    val maxMsgId = parsed.mapNotNull { it.id.toLongOrNull() }.maxOrNull()
                    if (maxMsgId != null && maxMsgId > 0L) {
                        markChatRead(chatId, maxMsgId)
                    }
                }
            } finally {
                if (trackLoading && generationFence.isCurrent(capturedGen)) {
                    _state.update { cur ->
                        if (chatId in cur.loadingMessagesChatIds) {
                            cur.copy(loadingMessagesChatIds = cur.loadingMessagesChatIds - chatId)
                        } else cur
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // WebSocket Engine (/api/v1/ws): URL-Encoded Token, Exponential Backoff,
    // 401 Stop-Loop, Ping Heartbeat, Foreground Recovery, PTS Gap Recovery
    // ------------------------------------------------------------------------

    fun onAppForegrounded() {
        val cur = _state.value
        if (!cur.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val needsReconnect: Boolean
        val ep: String?
        val tok: String?
        synchronized(wsLifecycleLock) {
            val now = System.currentTimeMillis()
            val pongStale = lastWsPingSentAtMs > lastWsPongAtMs && (now - lastWsPingSentAtMs) > 15_000L
            needsReconnect = wsShouldReconnect && (serverWebSocket == null || !cur.serverWsConnected || pongStale)
            if (needsReconnect) {
                wsReconnectAttempt = 0
                wsReconnectJob?.cancel()
                wsReconnectJob = null
            }
            ep = wsEndpoint
            tok = wsToken
        }
        if (needsReconnect && !ep.isNullOrBlank() && !tok.isNullOrBlank()) {
            openWebSocketInternal(ep, tok, capturedGen, isReconnect = true)
        } else {
            syncPtsGapRecovery(capturedGen)
        }
        refreshChatsFromServer()
        val activeCid = cur.activeChatId
        val activeNum = activeCid?.toLongOrNull()
        val activeChat = cur.activeChat
        if (activeCid != null && activeNum != null && activeChat?.isSecretChat != true && activeChat?.kind != ConversationKind.SECRET) {
            fetchServerMessagesForChat(activeCid, activeNum, limit = 50, markReadAfterLoad = false, trackLoading = false)
        }
    }

    private fun startWsAppHeartbeat(webSocket: WebSocket, capturedGen: Long) {
        wsHeartbeatJob?.cancel()
        lastWsPongAtMs = System.currentTimeMillis()
        lastWsPingSentAtMs = 0L
        wsHeartbeatJob = viewModelScope.launch {
            while (isActive && generationFence.isCurrent(capturedGen)) {
                delay(25_000L)
                val isStillCurrent = synchronized(wsLifecycleLock) {
                    serverWebSocket === webSocket && generationFence.isCurrent(capturedGen)
                }
                if (!isStillCurrent) break
                val now = System.currentTimeMillis()
                if (lastWsPingSentAtMs > lastWsPongAtMs && (now - lastWsPingSentAtMs) > 30_000L) {
                    // Half-open zombie socket detected: force close so onFailure/onClosed triggers clean reconnect
                    runCatching { webSocket.close(1001, "heartbeat_timeout") }
                    break
                }
                lastWsPingSentAtMs = now
                val sent = runCatching { webSocket.send("""{"type":"Ping"}""") }.getOrDefault(false)
                if (!sent) {
                    runCatching { webSocket.close(1001, "ping_send_failed") }
                    break
                }
            }
        }
    }

    private fun startDisconnectedFallbackPoll(capturedGen: Long) {
        if (wsFallbackPollJob?.isActive == true) return
        wsFallbackPollJob = viewModelScope.launch {
            var tick = 0
            while (isActive && generationFence.isCurrent(capturedGen)) {
                delay(5_000L)
                val cur = _state.value
                if (cur.serverWsConnected || !cur.isAuthenticated || !wsShouldReconnect) break
                val activeCid = cur.activeChatId
                val activeNum = activeCid?.toLongOrNull()
                val activeChat = cur.activeChat
                if (activeCid != null && activeNum != null && activeChat?.isSecretChat != true && activeChat?.kind != ConversationKind.SECRET) {
                    fetchServerMessagesForChat(activeCid, activeNum, limit = 30, markReadAfterLoad = false, trackLoading = false)
                }
                if (tick % 3 == 0) {
                    refreshChatsFromServer()
                }
                tick += 1
            }
        }
    }

    private fun connectServerWebSocket(endpoint: String, token: String, capturedGen: Long) {
        disconnectServerWebSocket(clearIntent = false)
        synchronized(wsLifecycleLock) {
            if (!generationFence.isCurrent(capturedGen)) return
            wsEndpoint = endpoint
            wsToken = token
            wsShouldReconnect = true
            wsReconnectAttempt = 0
        }
        openWebSocketInternal(endpoint, token, capturedGen, isReconnect = false)
    }

    private fun openWebSocketInternal(endpoint: String, token: String, capturedGen: Long, isReconnect: Boolean) {
        if (!generationFence.isCurrent(capturedGen) || !wsShouldReconnect) return
        val clean = endpoint.trim().trimEnd('/')
        val wsBase = when {
            clean.startsWith("https://") -> "wss://" + clean.removePrefix("https://")
            clean.startsWith("http://") -> "ws://" + clean.removePrefix("http://")
            clean.startsWith("ws://") || clean.startsWith("wss://") -> clean
            else -> "ws://$clean"
        }
        val encodedToken = URLEncoder.encode(token, "UTF-8").replace("+", "%20")
        val req = Request.Builder()
            .url("$wsBase/api/v1/ws?token=$encodedToken")
            .header("Authorization", "Bearer $token")
            .build()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val active = synchronized(wsLifecycleLock) {
                    serverWebSocket === webSocket && generationFence.isCurrent(capturedGen)
                }
                if (!active) {
                    runCatching { webSocket.close(1000, "superseded") }
                    return
                }
                val wasReconnect = isReconnect || wsReconnectAttempt > 0
                wsReconnectAttempt = 0
                wsFallbackPollJob?.cancel()
                wsFallbackPollJob = null
                startWsAppHeartbeat(webSocket, capturedGen)
                _state.update { cur ->
                    cur.copy(
                        serverWsConnected = true,
                        syncStatusLabel = if (cur.syncStatusLabel == "同步中…") cur.syncStatusLabel else "信息",
                        syncBannerText = null,
                    )
                }
                if (wasReconnect) {
                    syncPtsGapRecovery(capturedGen)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val active = synchronized(wsLifecycleLock) {
                    serverWebSocket === webSocket && generationFence.isCurrent(capturedGen)
                }
                if (!active) return
                lastWsPongAtMs = System.currentTimeMillis()
                runCatching {
                    val obj = JSONObject(text)
                    handleWsServerFrame(obj, capturedGen)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                val wasCurrent = synchronized(wsLifecycleLock) {
                    if (serverWebSocket !== webSocket) {
                        false
                    } else {
                        serverWebSocket = null
                        wsHeartbeatJob?.cancel()
                        wsHeartbeatJob = null
                        true
                    }
                }
                if (!wasCurrent) return
                if (!generationFence.isCurrent(capturedGen)) return
                _state.update { cur ->
                    cur.copy(
                        serverWsConnected = false,
                        syncBannerText = if (code != 1000 && wsShouldReconnect) {
                            if (isEnglishLanguage(cur.uiLanguage)) "Connecting…" else "正在重新连接…"
                        } else null,
                    )
                }
                if (code != 1000 && wsShouldReconnect) {
                    scheduleWsReconnect(capturedGen)
                    startDisconnectedFallbackPoll(capturedGen)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val wasCurrent = synchronized(wsLifecycleLock) {
                    if (serverWebSocket !== webSocket) {
                        false
                    } else {
                        serverWebSocket = null
                        wsHeartbeatJob?.cancel()
                        wsHeartbeatJob = null
                        true
                    }
                }
                if (!wasCurrent) return
                if (!generationFence.isCurrent(capturedGen)) return
                _state.update { cur ->
                    cur.copy(
                        serverWsConnected = false,
                        syncBannerText = if (wsShouldReconnect && response?.code != 401) {
                            if (isEnglishLanguage(cur.uiLanguage)) "Connecting…" else "正在重新连接…"
                        } else null,
                    )
                }
                if (response?.code == 401) {
                    wsShouldReconnect = false
                    handleUnauthorizedSession("HTTP 401: WebSocket unauthorized", capturedGen)
                    return
                }
                if (wsShouldReconnect) {
                    scheduleWsReconnect(capturedGen)
                    startDisconnectedFallbackPoll(capturedGen)
                }
            }
        }

        val staleSocket: WebSocket?
        synchronized(wsLifecycleLock) {
            if (!generationFence.isCurrent(capturedGen) || !wsShouldReconnect) return
            staleSocket = serverWebSocket
            wsConnectCounter.incrementAndGet()
            serverWebSocket = wsHttpClient.newWebSocket(req, listener)
        }
        runCatching { staleSocket?.close(1000, "superseded") }
    }

    private fun scheduleWsReconnect(capturedGen: Long) {
        if (!wsShouldReconnect || !generationFence.isCurrent(capturedGen)) return
        wsReconnectJob?.cancel()
        val attempt = wsReconnectAttempt
        wsReconnectAttempt = (attempt + 1).coerceAtMost(10)
        val base = minOf(30_000L, wsBaseBackoffMs * (1L shl minOf(attempt, 5)))
        val jittered = (base * (0.75 + Random.nextDouble() * 0.5)).toLong()
        val minBound = minOf(500L, wsBaseBackoffMs)
        val delayMs = jittered.coerceIn(minBound, 30_000L)
        wsReconnectJob = viewModelScope.launch {
            delay(delayMs)
            if (!wsShouldReconnect || !generationFence.isCurrent(capturedGen)) return@launch
            val ep = wsEndpoint ?: return@launch
            val tok = wsToken ?: return@launch
            openWebSocketInternal(ep, tok, capturedGen, isReconnect = true)
        }
    }

    private fun syncPtsGapRecovery(capturedGen: Long) {
        viewModelScope.launch {
            val maxPages = 10
            var pagesFetched = 0
            while (pagesFetched < maxPages && generationFence.isCurrent(capturedGen)) {
                pagesFetched += 1
                val chatPtsJson = JSONObject()
                chatPtsMap.forEach { (cid, pts) -> chatPtsJson.put(cid.toString(), pts) }
                val params = JSONObject().put("liveNetwork", true)
                if (chatPtsJson.length() > 0) params.put("chatPts", chatPtsJson)
                val result = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.syncDifference", params)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                val resp = result.getOrElse { err ->
                    if (isUnauthorizedError(err)) {
                        handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        // Graceful fallback when syncDifference fails: refresh dialog list + active chat
                        refreshChatsFromServer()
                        val cur = _state.value
                        val activeCid = cur.activeChatId
                        val activeNum = activeCid?.toLongOrNull()
                        if (activeCid != null && activeNum != null && cur.activeChat?.isSecretChat != true) {
                            fetchServerMessagesForChat(activeCid, activeNum, limit = 50, markReadAfterLoad = false, trackLoading = false)
                        }
                    }
                    return@launch
                }

                // Consume canonical `other_updates` + legacy `updates`
                val seenUpdates = HashSet<String>()
                fun dispatchUpdatesArray(arr: JSONArray?) {
                    if (arr == null) return
                    for (i in 0 until arr.length()) {
                        val u = arr.optJSONObject(i) ?: continue
                        val dedupKey = u.toString()
                        if (!seenUpdates.add(dedupKey)) continue
                        val fallbackChat = u.optLong("chat_id").takeIf { it != 0L }
                        val ptsVal = u.optLong("pts", 0L)
                        if (fallbackChat != null && ptsVal > 0L) {
                            chatPtsMap[fallbackChat] = maxOf(chatPtsMap[fallbackChat] ?: 0L, ptsVal)
                        }
                        val ev = u.optJSONObject("event") ?: u
                        handleUpdateEvent(ev, fallbackChat, capturedGen)
                    }
                }
                dispatchUpdatesArray(resp.optJSONArray("other_updates"))
                dispatchUpdatesArray(resp.optJSONArray("updates"))

                // Consume canonical `new_messages` + legacy `messages`
                val seenMsgKeys = HashSet<String>()
                fun dispatchMessagesArray(arr: JSONArray?) {
                    if (arr == null) return
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val cid = m.optLong("chat_id").takeIf { it != 0L } ?: continue
                        val mid = m.optLong("id").takeIf { it > 0L } ?: m.optLong("message_id").takeIf { it > 0L }
                        val key = if (mid != null) "$cid:$mid" else m.toString()
                        if (!seenMsgKeys.add(key)) continue
                        applyIncomingNewMessage(m, cid, capturedGen)
                    }
                }
                dispatchMessagesArray(resp.optJSONArray("new_messages"))
                dispatchMessagesArray(resp.optJSONArray("messages"))

                val respChatId = resp.optLong("chat_id").takeIf { it != 0L }
                val respPts = resp.optLong("current_pts").takeIf { it > 0L } ?: resp.optLong("pts", 0L)
                if (respChatId != null && respPts > 0L) {
                    chatPtsMap[respChatId] = maxOf(chatPtsMap[respChatId] ?: 0L, respPts)
                }

                if (resp.optBoolean("snapshot_required", false)) {
                    refreshAllFromHost()
                    return@launch
                }
                val hasMore = resp.optBoolean("has_more", false)
                val madeProgress = seenUpdates.isNotEmpty() || seenMsgKeys.isNotEmpty()
                if (!hasMore || !madeProgress) break
            }
        }
    }

    internal fun handleWsServerFrame(frame: JSONObject, capturedGen: Long) {
        if (!generationFence.isCurrent(capturedGen)) return
        val frameType = frame.optNonNullString("type")
        if (frameType.isBlank()) {
            // Legacy flat frame fallback
            val cid = frame.optLong("chat_id").takeIf { it != 0L }
                ?: frame.optJSONObject("message")?.optLong("chat_id")?.takeIf { it != 0L }
            if (cid != null) {
                applyIncomingNewMessage(frame.optJSONObject("message") ?: frame, cid)
            }
            return
        }
        val payload = frame.optJSONObject("payload")
        when (frameType) {
            "Pong" -> {
                lastWsPongAtMs = System.currentTimeMillis()
            }
            "Error" -> {
                val code = payload?.optInt("code", 0) ?: 0
                val msg = payload?.optNonNullString("message").orEmpty()
                if (code == 401) {
                    wsShouldReconnect = false
                    handleUnauthorizedSession("WS Error 401: $msg", capturedGen)
                }
            }
            "Ack" -> {
                val msgId = payload?.optLong("message_id")?.takeIf { it > 0L }?.toString()
                val nonce = parseClientNonceValue(payload)
                val ackChatId = payload?.optLong("chat_id")?.takeIf { it != 0L }?.toString()
                if (msgId != null && nonce != null) {
                    ackChatId?.let { chatMessagesEpochFor(it).incrementAndGet() }
                    _state.update { cur ->
                        val nextMap = cur.messagesByChat.mapValues { (cid, list) ->
                            if (ackChatId != null && cid != ackChatId) {
                                list
                            } else {
                                val hasMatch = list.any { it.clientNonce == nonce || it.id == msgId }
                                if (!hasMatch) {
                                    list
                                } else {
                                    chatMessagesEpochFor(cid).incrementAndGet()
                                    val existingServer = list.firstOrNull { it.id == msgId }
                                    val anyRead = existingServer?.deliveryState == "read" ||
                                        list.any { it.clientNonce == nonce && it.deliveryState == "read" }
                                    val mergedState = if (anyRead) "read" else "sent"
                                    if (existingServer != null) {
                                        list.filterNot { it.clientNonce == nonce && it.id != msgId }.map { m ->
                                            if (m.id == msgId) m.copy(deliveryState = mergedState) else m
                                        }
                                    } else {
                                        list.map { m ->
                                            if (m.clientNonce == nonce) {
                                                m.copy(
                                                    id = msgId,
                                                    deliveryState = if (m.deliveryState == "read") "read" else "sent",
                                                )
                                            } else m
                                        }
                                    }
                                }
                            }
                        }
                        cur.copy(messagesByChat = nextMap)
                    }
                }
            }
            "Update" -> {
                if (payload != null) handleUpdateEvent(payload, null, capturedGen)
            }
            "PtsPush" -> {
                if (payload != null) {
                    val cid = payload.optLong("chat_id").takeIf { it != 0L }
                    val pts = payload.optLong("pts", 0L)
                    if (cid != null && pts > 0L) chatPtsMap[cid] = maxOf(chatPtsMap[cid] ?: 0L, pts)
                    val ev = payload.optJSONObject("event")
                    if (ev != null) handleUpdateEvent(ev, cid, capturedGen)
                }
            }
            "SyncDiff" -> {
                if (payload != null) {
                    val cid = payload.optLong("chat_id").takeIf { it != 0L }
                    val pts = payload.optLong("current_pts").takeIf { it > 0L } ?: payload.optLong("pts", 0L)
                    if (cid != null && pts > 0L) chatPtsMap[cid] = maxOf(chatPtsMap[cid] ?: 0L, pts)
                    val newMsgs = payload.optJSONArray("new_messages")
                    if (newMsgs != null) {
                        for (i in 0 until newMsgs.length()) {
                            val m = newMsgs.optJSONObject(i) ?: continue
                            val msgCid = m.optLong("chat_id").takeIf { it != 0L } ?: cid
                            if (msgCid != null) applyIncomingNewMessage(m, msgCid, capturedGen)
                        }
                    }
                    val otherUpdates = payload.optJSONArray("other_updates")
                    if (otherUpdates != null) {
                        for (i in 0 until otherUpdates.length()) {
                            otherUpdates.optJSONObject(i)?.let { handleUpdateEvent(it, cid, capturedGen) }
                        }
                    }
                    val ptsUpdates = payload.optJSONArray("updates")
                    if (ptsUpdates != null) {
                        for (i in 0 until ptsUpdates.length()) {
                            val pu = ptsUpdates.optJSONObject(i) ?: continue
                            val ev = pu.optJSONObject("event") ?: pu
                            handleUpdateEvent(ev, pu.optLong("chat_id").takeIf { it != 0L } ?: cid, capturedGen)
                        }
                    }
                    if (payload.optBoolean("snapshot_required", false)) {
                        refreshAllFromHost()
                    }
                }
            }
            else -> {
                // Direct UpdateEvent frame (if server sends UpdateEvent unwrapped)
                handleUpdateEvent(frame, null, capturedGen)
            }
        }
    }

    private fun handleUpdateEvent(event: JSONObject, fallbackChatId: Long?, capturedGen: Long) {
        if (!generationFence.isCurrent(capturedGen)) return
        val type = event.optNonNullString("type")
        val data = event.optJSONObject("data") ?: JSONObject()
        val chatIdNum = data.optLong("chat_id").takeIf { it != 0L }
            ?: data.optLong("chatId").takeIf { it != 0L }
            ?: fallbackChatId
        val chatIdStr = chatIdNum?.toString()

        when (type) {
            "NewMessage", "MessageCreated" -> {
                val cid = data.optLong("chat_id").takeIf { it != 0L }
                    ?: data.optLong("chatId").takeIf { it != 0L }
                    ?: fallbackChatId
                    ?: return
                val msgPayload = data.optJSONObject("message") ?: data
                applyIncomingNewMessage(msgPayload, cid, capturedGen)
            }
            "EditMessage" -> {
                val cidNum = data.optLong("chat_id").takeIf { it != 0L }
                    ?: data.optLong("chatId").takeIf { it != 0L }
                    ?: fallbackChatId
                    ?: return
                val cid = cidNum.toString()
                val msgPayload = data.optJSONObject("message") ?: data
                val msgId = msgPayload.optLong("id").takeIf { it > 0L }?.toString()
                    ?: msgPayload.optLong("message_id").takeIf { it > 0L }?.toString()
                    ?: return
                chatMessagesEpochFor(cid).incrementAndGet()
                val chatSnap = _state.value.chats.firstOrNull { it.id == cid }
                val parsed = parseServerMessageJson(msgPayload, cid, currentServerUserId, chatSnap?.readOutboxMaxId ?: 0L)
                val newText = parsed?.rawMarkdownText ?: extractMessageText(msgPayload)
                val (plain, ents) = if (parsed != null) {
                    parsed.text to parsed.entities
                } else {
                    TelegramEntitiesEngine.parseMarkdownAndAutoEntities(newText)
                }
                val senderNum = msgPayload.optLong("sender_id", -1L)
                val isBotSender = (chatSnap?.isBot == true && parsed?.outgoing != true) ||
                    (senderNum > 0L && _state.value.fabushiBots.any { it.botUserId == senderNum })

                _state.update { cur ->
                    val list = cur.messagesByChat[cid].orEmpty()
                    val existing = list.firstOrNull { it.id == msgId }
                    val updatedList = if (existing != null) {
                        val isBotStreamEdit = isBotSender && !existing.outgoing
                        val mergedItem = existing.copy(
                            text = if (plain.isNotEmpty()) plain else existing.text,
                            rawMarkdownText = newText.takeIf { it.isNotEmpty() } ?: existing.rawMarkdownText,
                            entities = if (plain.isNotEmpty()) ents else existing.entities,
                            edited = if (isBotStreamEdit) existing.edited else true,
                            inlineKeyboard = parsed?.inlineKeyboard?.takeIf { it.isNotEmpty() } ?: existing.inlineKeyboard,
                            turnTrace = parsed?.turnTrace ?: existing.turnTrace,
                            askUiBlock = parsed?.askUiBlock ?: existing.askUiBlock,
                            planCard = parsed?.planCard ?: existing.planCard,
                            toolCallsJson = parsed?.toolCallsJson ?: existing.toolCallsJson,
                            reasoning = parsed?.reasoning ?: existing.reasoning,
                            mediaCaption = parsed?.mediaCaption ?: existing.mediaCaption,
                        )
                        list.map { if (it.id == msgId) mergedItem else it }
                    } else if (parsed != null) {
                        val inserted = parsed.copy(edited = if (isBotSender && !parsed.outgoing) false else parsed.edited)
                        (list + inserted).sortedWith(
                            compareBy<TelegramMessageItem> { it.timestampMs }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
                        )
                    } else {
                        list
                    }
                    val latestMsg = updatedList.lastOrNull()
                    val updatedChats = if (latestMsg?.id == msgId && plain.isNotBlank()) {
                        val previewSnippet = plain.lineSequence().firstOrNull().orEmpty().take(72)
                        cur.chats.map { c -> if (c.id == cid) c.copy(preview = previewSnippet) else c }
                    } else {
                        cur.chats
                    }
                    val nextTraces = parsed?.turnTrace?.let { cur.turnTracesByMessage + (msgId to it) } ?: cur.turnTracesByMessage
                    val nextAsks = parsed?.askUiBlock?.let { cur.askUiBlocksByMessage + (msgId to it) } ?: cur.askUiBlocksByMessage
                    cur.copy(
                        messagesByChat = cur.messagesByChat + (cid to updatedList),
                        chats = updatedChats,
                        turnTracesByMessage = nextTraces,
                        askUiBlocksByMessage = nextAsks,
                        inChatSearchState = refreshInChatSearchForMessages(cur, cid, updatedList),
                    )
                }
                parsed?.planCard?.let { plan -> agentResilienceController.upsertChatPlan(cid, plan) }
                if (parsed != null && (plain.isNotEmpty() || parsed.mediaBlobId != null || parsed.inlineKeyboard.isNotEmpty())) {
                    cacheMessageJsonAsync(cidNum, msgPayload, capturedGen)
                }
            }
            "DeleteMessages" -> {
                val cid = chatIdStr ?: return
                val arr = data.optJSONArray("message_ids") ?: return
                val deletedIds = buildSet {
                    for (i in 0 until arr.length()) {
                        arr.optLong(i).takeIf { it > 0L }?.toString()?.let(::add)
                    }
                }
                if (deletedIds.isEmpty()) return
                deletedIds.forEach { recordDeleteTombstone(cid, it) }
                chatMessagesEpochFor(cid).incrementAndGet()
                chatPinsEpochFor(cid).incrementAndGet()
                _state.update { cur ->
                    val remaining = cur.messagesByChat[cid].orEmpty().filterNot { it.id in deletedIds }
                    val updatedChats = cur.chats.map { c ->
                        if (c.id == cid) c.copy(pinnedMessageIds = c.pinnedMessageIds.filterNot { it in deletedIds }) else c
                    }
                    cur.copy(
                        messagesByChat = cur.messagesByChat + (cid to remaining),
                        chats = updatedChats,
                        inChatSearchState = refreshInChatSearchForMessages(cur, cid, remaining),
                    )
                }
            }
            "UserTyping" -> {
                val cid = chatIdStr ?: return
                val action = data.optNonNullString("action", "typing").lowercase()
                typingTimeoutJobs[cid]?.cancel()
                if (action == "cancel") {
                    _state.update { cur ->
                        cur.copy(chats = cur.chats.map { if (it.id == cid) it.copy(typingLabel = null) else it })
                    }
                } else {
                    val label = when (action) {
                        "upload_photo" -> "正在发送图片…"
                        "upload_document" -> "正在发送文件…"
                        "record_voice" -> "正在录制语音…"
                        else -> "正在输入…"
                    }
                    _state.update { cur ->
                        cur.copy(chats = cur.chats.map { if (it.id == cid) it.copy(typingLabel = label) else it })
                    }
                    typingTimeoutJobs[cid] = viewModelScope.launch {
                        delay(5_000L)
                        if (!generationFence.isCurrent(capturedGen)) return@launch
                        _state.update { cur ->
                            cur.copy(chats = cur.chats.map { if (it.id == cid && it.typingLabel == label) it.copy(typingLabel = null) else it })
                        }
                    }
                }
            }
            "ChatAction" -> {
                val cid = chatIdStr ?: return
                val actionName = data.optNonNullString("action")
                val actionPayload = data.optJSONObject("payload")
                when (actionName) {
                    "TitleChanged" -> {
                        val title = actionPayload?.optNonNullString("new_title").orEmpty()
                            .ifBlank { actionPayload?.optNonNullString("title").orEmpty() }
                        if (title.isNotBlank()) {
                            _state.update { cur ->
                                cur.copy(chats = cur.chats.map { if (it.id == cid) it.copy(title = title) else it })
                            }
                        }
                    }
                    "PinnedMessageChanged" -> {
                        val pid = actionPayload?.optLong("message_id")?.takeIf { it > 0L }?.toString()
                        applyPinnedMessageIdsToChat(cid, if (pid != null) listOf(pid) else emptyList())
                    }
                }
            }
            "ReadHistory" -> {
                val cid = chatIdStr ?: return
                val maxId = data.optLong("max_id", 0L)
                val isOutbox = data.optBoolean("is_outbox", false)
                if (isOutbox) {
                    applyReadOutbox(cid, maxId)
                } else {
                    val unread = data.optInt("unread_count", 0)
                    _state.update { cur ->
                        cur.copy(
                            chats = cur.chats.map { c ->
                                if (c.id == cid) c.copy(unreadCount = unread, readInboxMaxId = maxOf(c.readInboxMaxId, maxId)) else c
                            },
                        )
                    }
                }
            }
            "ReadHistoryOut" -> {
                val cid = chatIdStr ?: return
                applyReadOutbox(cid, data.optLong("max_id", 0L))
            }
            "ReadHistoryIn" -> {
                val cid = chatIdStr ?: return
                val maxId = data.optLong("max_id", 0L)
                _state.update { cur ->
                    cur.copy(
                        chats = cur.chats.map { c ->
                            if (c.id == cid) c.copy(unreadCount = 0, readInboxMaxId = maxOf(c.readInboxMaxId, maxId)) else c
                        },
                    )
                }
            }
            "MessageReactions", "ReactionUpdated" -> {
                val cid = chatIdStr ?: return
                val msgId = data.optLong("message_id").takeIf { it > 0L }?.toString() ?: return
                if (inFlightReactions.containsKey("$cid:$msgId")) return
                val arr = data.optJSONArray("reactions") ?: return
                chatMessagesEpochFor(cid).incrementAndGet()
                val reactions = parseReactionsArray(arr)
                updateMessageInChat(cid, msgId) { it.copy(reactions = reactions) }
            }
            "UserStatusChanged" -> {
                val uid = data.optLong("user_id").takeIf { it > 0L } ?: return
                val statusStr = data.optNonNullString("status", "").lowercase()
                val online = statusStr == "online"
                _state.update { cur ->
                    cur.copy(
                        chats = cur.chats.map { c ->
                            if (c.peerUserId == uid) c.copy(online = online) else c
                        },
                    )
                }
            }
            "PinnedMessageChanged" -> {
                val cid = chatIdStr ?: return
                val mid = if (data.has("message_id") && !data.isNull("message_id")) data.optLong("message_id").takeIf { it > 0L }?.toString() else null
                if (!inFlightMessagePins.containsKey(cid)) {
                    chatPinsEpochFor(cid).incrementAndGet()
                    chatsEpoch.incrementAndGet()
                    applyPinnedMessageIdsToChat(cid, if (mid != null) listOf(mid) else emptyList())
                }
            }
            "PinnedMessagesChanged" -> {
                val cid = chatIdStr ?: return
                if (inFlightMessagePins.containsKey(cid)) return
                chatPinsEpochFor(cid).incrementAndGet()
                chatsEpoch.incrementAndGet()
                val arr = data.optJSONArray("pinned_ids") ?: data.optJSONArray("pinned_message_ids") ?: JSONArray()
                val pins = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optLong(i).takeIf { it > 0L }?.toString()?.let(::add)
                    }
                }
                applyPinnedMessageIdsToChat(cid, pins)
            }
            "PollUpdated" -> {
                val cid = chatIdStr ?: return
                val msgId = data.optLong("message_id").takeIf { it > 0L }?.toString()
                val pollObj = data.optJSONObject("poll") ?: return
                val parsedPoll = parsePollObject(pollObj) ?: return
                val pollId = pollObj.optNonNullString("id").ifBlank { null }
                _state.update { cur ->
                    val msgs = cur.messagesByChat[cid].orEmpty().map { m ->
                        if ((msgId != null && m.id == msgId) || (pollId != null && m.pollId == pollId)) {
                            m.copy(poll = parsedPoll, pollId = pollId ?: m.pollId)
                        } else m
                    }
                    cur.copy(messagesByChat = cur.messagesByChat + (cid to msgs))
                }
            }
            "TodoUpdated" -> {
                val cid = chatIdStr ?: return
                val msgId = data.optLong("message_id").takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("message_id")
                    ?: return
                val todoObj = data.optJSONObject("todo") ?: data
                val title = todoObj.optNullableString("title")
                val parsedItems = parseTodoItems(todoObj.optJSONArray("items"))
                updateMessageInChat(cid, msgId) { msg ->
                    msg.copy(
                        text = title?.ifBlank { msg.text } ?: msg.text,
                        todoTitle = title ?: msg.todoTitle,
                        todoItems = if (parsedItems.isNotEmpty()) parsedItems else msg.todoItems,
                    )
                }
            }
            "DraftUpdated" -> {
                val cid = chatIdStr ?: return
                if (agentResilienceController.isSecretChatCleartextBlocked(cid) != null) return
                val draftObj = data.optJSONObject("draft")
                val draftText = draftObj?.optNonNullString("text").orEmpty()
                chatDraftEpochFor(cid).incrementAndGet()
                _state.update { cur ->
                    cur.copy(chats = cur.chats.map { if (it.id == cid) it.copy(draftText = draftText) else it })
                }
            }
            "ForumTopicChanged" -> {
                val cid = chatIdStr ?: return
                val topicObj = data.optJSONObject("topic") ?: return
                val tid = topicObj.optLong("id").takeIf { it > 0L }?.toString()
                    ?: topicObj.optNonNullString("topic_id").ifBlank { return }
                val topic = TelegramForumTopic(
                    id = tid,
                    conversationId = cid,
                    title = topicObj.optNonNullString("title", "话题 #$tid"),
                    iconEmoji = topicObj.optNonNullString("icon_emoji", "💡"),
                    isPinned = topicObj.optBoolean("is_pinned", false),
                    isClosed = topicObj.optBoolean("is_closed", false),
                )
                _state.update { cur ->
                    val list = cur.topicsByChat[cid].orEmpty().filterNot { it.id == tid } + topic
                    cur.copy(topicsByChat = cur.topicsByChat + (cid to list))
                }
            }
            "FolderChanged" -> {
                val folderObj = data.optJSONObject("folder") ?: return
                val parsed = parseServerFolderObject(folderObj) ?: return
                foldersEpoch.incrementAndGet()
                _state.update { cur ->
                    val builtIn = cur.folderTabs.filter { it.isBuiltIn }
                    val custom = cur.folderTabs.filterNot { it.isBuiltIn }.filterNot { it.id == parsed.id } + parsed
                    cur.copy(folderTabs = builtIn + custom)
                }
            }
            "StoryUpdated" -> {
                val storyObj = data.optJSONObject("story") ?: return
                val sid = storyObj.optNonNullString("id").ifBlank { return }
                val item = TelegramStoryItem(
                    id = sid,
                    authorId = storyObj.optNonNullString("author_id"),
                    authorName = storyObj.optNonNullString("author_name"),
                    avatarSeed = storyObj.optNonNullString("author_id", sid),
                    headline = storyObj.optNonNullString("headline"),
                    caption = storyObj.optNonNullString("caption"),
                    viewCount = storyObj.optInt("view_count", 0),
                    reactionsCount = storyObj.optInt("reactions_count", 0),
                )
                _state.update { cur ->
                    cur.copy(stories = listOf(item) + cur.stories.filterNot { it.id == sid })
                }
            }
            "BotActivityChanged" -> {
                val botUserId = data.optLong("bot_user_id", 0L)
                val execState = data.optNonNullString("state", "").trim().lowercase()
                val detail = data.optNullableString("detail")
                val turnKind = data.optNullableString("turn_kind")
                    ?: data.optNullableString("active_turn_kind")
                    ?: data.optNullableString("turnKind")
                    ?: if (execState == "routine_running") "routine-run" else ""
                val isIdle = execState.isEmpty() || execState == "idle"
                botsEpoch.incrementAndGet()
                val uiLang = _state.value.uiLanguage
                val subtitle = formatBotActivitySubtitle(execState, detail, uiLang)
                val matchedChats = mutableListOf<Pair<String, String>>()
                _state.update { cur ->
                    val updatedBots = cur.fabushiBots.map { b ->
                        if (botUserId > 0L && b.botUserId == botUserId) b.copy(executionState = execState) else b
                    }
                    val updatedChats = cur.chats.map { c ->
                        val matches = (chatIdStr != null && c.id == chatIdStr) || (botUserId > 0L && c.peerUserId == botUserId)
                        if (matches) {
                            matchedChats += (c.id to c.title)
                            c.copy(
                                typingLabel = subtitle,
                                botExecutionState = execState,
                                botActivityDetail = detail,
                                activeTurnKind = if (isIdle) "" else turnKind.ifBlank { c.activeTurnKind },
                            )
                        } else c
                    }
                    val nextHud = cur.streamingHudByChat.toMutableMap()
                    val nextCompaction = cur.contextUsageByChat.toMutableMap()
                    matchedChats.forEach { (cid, _) ->
                        if (isIdle) {
                            streamStartMsByChat.remove(cid)
                            nextHud[cid]?.let { prevHud -> nextHud[cid] = prevHud.copy(active = false, phase = "") }
                            nextCompaction[cid]?.let { usage ->
                                if (usage.compacting) {
                                    nextCompaction[cid] = usage.copy(
                                        compacting = false,
                                        compactionFinishedAtMs = usage.compactionFinishedAtMs ?: System.currentTimeMillis(),
                                    )
                                }
                            }
                        } else {
                            val startMs = streamStartMsByChat.computeIfAbsent(cid) { System.currentTimeMillis() }
                            val prevHud = nextHud[cid] ?: StreamingSessionHudState(chatId = cid)
                            nextHud[cid] = prevHud.copy(
                                active = true,
                                elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
                                phase = execState,
                            )
                        }
                    }
                    cur.copy(
                        fabushiBots = updatedBots,
                        chats = updatedChats,
                        streamingHudByChat = nextHud,
                        contextUsageByChat = nextCompaction,
                        streamingRevealOverlayByMessage = if (isIdle && matchedChats.isNotEmpty()) {
                            val chatMsgIds = matchedChats.flatMap { (cid, _) -> cur.messagesByChat[cid].orEmpty().map { it.id } }.toSet()
                            cur.streamingRevealOverlayByMessage.filterKeys { it !in chatMsgIds }
                        } else {
                            cur.streamingRevealOverlayByMessage
                        },
                    )
                }
                matchedChats.forEach { (cid, title) ->
                    syncActiveSleepBackgroundTask(cid, title, execState, detail)
                    if (isIdle) {
                        drainNextQueuedMessageIfIdle(cid)
                        val cur = _state.value
                        val numId = cid.toLongOrNull()
                        if (cur.isAuthenticated && numId != null && cur.activeChatId == cid) {
                            val nowMs = System.currentTimeMillis()
                            val lastMs = botIdleRefreshLastMs[cid] ?: 0L
                            if (nowMs - lastMs >= 800L) {
                                botIdleRefreshLastMs[cid] = nowMs
                                fetchServerMessagesForChat(cid, numId, limit = 10, markReadAfterLoad = false, trackLoading = false)
                            }
                        }
                    }
                }
            }
            "StreamDelta", "BotStreamDelta", "StreamChunk" -> {
                val cid = chatIdStr ?: return
                val msgId = data.optLong("message_id").takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("message_id")
                    ?: data.optNullableString("messageId")
                    ?: return
                val delta = data.optNonNullString("delta").ifEmpty { data.optNonNullString("text_delta") }
                val fullText = data.optNullableString("full_text") ?: data.optNullableString("text")
                val outputTokens = data.optLong("output_tokens", data.optLong("tokens", 0L)).coerceAtLeast(0L)
                val startMs = streamStartMsByChat.computeIfAbsent(cid) { System.currentTimeMillis() }
                val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                _state.update { cur ->
                    val existingList = cur.messagesByChat[cid].orEmpty()
                    val existingMsg = existingList.firstOrNull { it.id == msgId }
                    val canonicalText = when {
                        fullText != null -> fullText
                        existingMsg != null -> existingMsg.text + delta
                        else -> delta
                    }
                    val (plain, ents) = TelegramEntitiesEngine.parseMarkdownAndAutoEntities(canonicalText)
                    val updatedMsgs = if (existingMsg != null) {
                        existingList.map { m ->
                            if (m.id == msgId) m.copy(text = plain, rawMarkdownText = canonicalText, entities = ents) else m
                        }
                    } else {
                        existingList + TelegramMessageItem(
                            id = msgId,
                            conversationId = cid,
                            senderId = data.optLong("sender_id").takeIf { it > 0L }?.toString() ?: "bot",
                            senderName = data.optNullableString("sender_name") ?: cur.chats.firstOrNull { it.id == cid }?.title ?: "Bot",
                            text = plain,
                            rawMarkdownText = canonicalText,
                            entities = ents,
                            outgoing = false,
                            time = nowTimeLabel(),
                            deliveryState = "sent",
                        )
                    }
                    val resolvedTokens = if (outputTokens > 0L) outputTokens else ContextUsageEngine.estimateTextTokens(canonicalText)
                    val tps = (resolvedTokens.toDouble() / (elapsedMs.toDouble() / 1000.0)).coerceAtLeast(0.0)
                    cur.copy(
                        messagesByChat = cur.messagesByChat + (cid to updatedMsgs),
                        streamingRevealOverlayByMessage = cur.streamingRevealOverlayByMessage + (msgId to plain),
                        streamingHudByChat = cur.streamingHudByChat + (
                            cid to StreamingSessionHudState(
                                chatId = cid,
                                active = true,
                                tokensPerSecond = tps,
                                outputTokens = resolvedTokens,
                                elapsedMs = elapsedMs,
                                phase = "streaming",
                            )
                            ),
                    )
                }
            }
            "Commentary", "ToolStart", "ToolEnd", "Done", "TurnDone", "StreamDone", "StreamError" -> {
                // R8: Flush transient streaming reveal overlay verbatim on Commentary, pre-tool ToolStart, Done, or StreamError
                val cid = chatIdStr
                val msgId = data.optLong("message_id").takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("message_id")
                    ?: data.optNullableString("messageId")
                val finalText = data.optNullableString("full_text") ?: data.optNullableString("text")
                val isTerminal = type == "Done" || type == "TurnDone" || type == "StreamDone" || type == "StreamError"
                _state.update { cur ->
                    var nextMsgs = cur.messagesByChat
                    if (cid != null && msgId != null && finalText != null) {
                        val (plain, ents) = TelegramEntitiesEngine.parseMarkdownAndAutoEntities(finalText)
                        nextMsgs = nextMsgs + (
                            cid to nextMsgs[cid].orEmpty().map { m ->
                                if (m.id == msgId) m.copy(text = plain, rawMarkdownText = finalText, entities = ents) else m
                            }
                            )
                    }
                    val nextOverlays = when {
                        msgId != null -> cur.streamingRevealOverlayByMessage - msgId
                        cid != null -> {
                            val ids = nextMsgs[cid].orEmpty().map { it.id }.toSet()
                            cur.streamingRevealOverlayByMessage.filterKeys { it !in ids }
                        }
                        else -> emptyMap()
                    }
                    val nextHud = if (cid != null && isTerminal) {
                        streamStartMsByChat.remove(cid)
                        val prev = cur.streamingHudByChat[cid]
                        if (prev != null) cur.streamingHudByChat + (cid to prev.copy(active = false, phase = type.lowercase())) else cur.streamingHudByChat
                    } else if (cid != null) {
                        val prev = cur.streamingHudByChat[cid] ?: StreamingSessionHudState(chatId = cid)
                        cur.streamingHudByChat + (cid to prev.copy(active = true, phase = type.lowercase()))
                    } else cur.streamingHudByChat
                    val nextCompaction = if (cid != null && isTerminal) {
                        val usage = cur.contextUsageByChat[cid]
                        if (usage != null && usage.compacting) {
                            cur.contextUsageByChat + (cid to usage.copy(compacting = false, compactionFinishedAtMs = System.currentTimeMillis()))
                        } else cur.contextUsageByChat
                    } else cur.contextUsageByChat
                    cur.copy(
                        messagesByChat = nextMsgs,
                        streamingRevealOverlayByMessage = nextOverlays,
                        streamingHudByChat = nextHud,
                        contextUsageByChat = nextCompaction,
                    )
                }
                if (cid != null && isTerminal) {
                    drainNextQueuedMessageIfIdle(cid)
                }
            }
            "CompactionStarted", "CompactionFinished" -> {
                val cid = chatIdStr ?: return
                val running = type == "CompactionStarted"
                val afterTokens = data.optLong("after_tokens", data.optLong("afterTokens", -1L)).takeIf { it >= 0L }
                _state.update { cur ->
                    val existing = cur.contextUsageByChat[cid] ?: ContextUsageState(chatId = cid)
                    val updated = if (running) {
                        existing.copy(
                            compacting = true,
                            compactionStartedAtMs = System.currentTimeMillis(),
                            compactionStatus = ContextCompactionStatus.RUNNING,
                        )
                    } else {
                        existing.copy(
                            compacting = false,
                            compactionFinishedAtMs = System.currentTimeMillis(),
                            compactionStatus = if (data.optBoolean("failed", false)) ContextCompactionStatus.FAILED else ContextCompactionStatus.COMPLETED,
                            usedTokens = afterTokens?.coerceAtMost(existing.windowTokens) ?: existing.usedTokens,
                            estimated = if (afterTokens != null) false else existing.estimated,
                        )
                    }
                    cur.copy(contextUsageByChat = cur.contextUsageByChat + (cid to updated))
                }
            }
            "ChatPlanUpdated", "ChatPlan", "PlanUpdated" -> {
                val cid = chatIdStr
                    ?: data.optLong("chat_id", 0L).takeIf { it > 0L }?.toString()
                    ?: data.optLong("chatId", 0L).takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("chat_id")
                    ?: data.optNullableString("chatId")
                    ?: return
                val planObj = data.optJSONObject("chat_plan")
                    ?: data.optJSONObject("chatPlan")
                    ?: data.optJSONObject("plan")
                    ?: data
                AgentPayloadParsers.parseChatPlanJson(planObj, cid)?.let { plan ->
                    agentResilienceController.upsertChatPlan(cid, plan)
                }
            }
            "TurnTraceUpdated", "TurnTrace" -> {
                val msgId = data.optLong("message_id", 0L).takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("message_id")
                    ?: data.optNullableString("messageId")
                    ?: return
                val traceObj = data.optJSONObject("turn_trace")
                    ?: data.optJSONObject("turnTrace")
                    ?: data.optJSONObject("trace")
                    ?: data
                AgentPayloadParsers.parseTurnTraceJson(traceObj, msgId)?.let { trace ->
                    agentResilienceController.recordTurnTrace(msgId, trace)
                }
            }
            "AskUiBlock", "AskUiRequested" -> {
                val msgId = data.optLong("message_id", 0L).takeIf { it > 0L }?.toString()
                    ?: data.optNullableString("message_id")
                    ?: data.optNullableString("messageId")
                    ?: return
                val askObj = data.optJSONObject("ask_ui")
                    ?: data.optJSONObject("askUi")
                    ?: data.optJSONObject("askUiBlock")
                    ?: data.optJSONObject("ui_block")
                    ?: data
                AgentPayloadParsers.parseAskUiBlockJson(askObj)?.let { block ->
                    agentResilienceController.recordAskUiBlock(msgId, block)
                }
            }
            "CallbackQueryAnswered" -> {
                val text = data.optNullableString("text") ?: data.optNullableString("message") ?: ""
                val showAlert = data.optBoolean("show_alert", data.optBoolean("showAlert", false))
                val url = data.optNullableString("url")
                if (!url.isNullOrBlank() && isSafeInChatBrowserUrl(url)) {
                    openInChatBrowser(url, text.ifBlank { "Bot Link" })
                } else if (showAlert && text.isNotBlank()) {
                    _state.update { cur -> cur.copy(activeCallbackAlert = "提示" to text) }
                } else if (text.isNotBlank()) {
                    postBanner(text)
                }
            }
            "SecretChatUpdated" -> {
                val cid = chatIdStr
                    ?: data.optNullableString("secret_chat_id")
                    ?: data.optNullableString("chat_id")
                    ?: return
                val scState = data.optNonNullString("state", "active")
                val fp = data.optNullableString("key_fingerprint") ?: data.optNullableString("keyFingerprint")
                val ttl = data.optInt("ttl_seconds", -1).takeIf { it >= 0 }
                agentResilienceController.handleSecretChatUpdatedWs(cid, scState, fp, ttl)
            }
            "GroupCallUpdated" -> {
                val cid = chatIdStr ?: return
                val participantsArrLen = data.optJSONArray("participants")?.length() ?: 0
                val participantCount = data.optInt(
                    "participant_count",
                    data.optInt("participants_count", participantsArrLen),
                ).coerceAtLeast(0)
                val active = data.optBoolean("active", participantCount > 0)
                val resolvedCount = if (active) participantCount else 0
                _state.update { cur ->
                    cur.copy(
                        chats = cur.chats.map { c ->
                            if (c.id == cid) c.copy(activeGroupCallParticipants = resolvedCount) else c
                        },
                    )
                }
            }
            "AdminLogEntryAdded" -> {
                val cid = chatIdStr ?: return
                val entryObj = data.optJSONObject("entry") ?: data
                val entry = ChatAdminLogEntry(
                    id = entryObj.optNullableString("id") ?: "alog-${System.currentTimeMillis()}",
                    chatId = cid,
                    actorName = entryObj.optNullableString("actor_name") ?: entryObj.optNullableString("actorName") ?: "Admin",
                    action = entryObj.optNullableString("action") ?: "update",
                    detail = entryObj.optNullableString("detail") ?: entryObj.optNullableString("summary") ?: "",
                    createdAtMs = entryObj.optLong("created_at_ms", System.currentTimeMillis()),
                )
                _state.update { cur ->
                    val existing = cur.adminLogByChat[cid].orEmpty().filterNot { it.id == entry.id }
                    cur.copy(adminLogByChat = cur.adminLogByChat + (cid to (listOf(entry) + existing).take(100)))
                }
            }
            "JoinRequestUpdated" -> {
                val cid = chatIdStr ?: return
                val reqObj = data.optJSONObject("request") ?: data
                val uid = reqObj.optLong("user_id", 0L).takeIf { it > 0L }?.toString()
                    ?: reqObj.optNullableString("user_id")
                    ?: ""
                val reqStatus = reqObj.optNonNullString("status", "pending").lowercase()
                _state.update { cur ->
                    val currentReqs = cur.joinRequestsByChat[cid].orEmpty()
                    val nextReqs = if (uid.isNotBlank()) {
                        if (reqStatus in setOf("approved", "declined", "rejected")) {
                            currentReqs.filterNot { it.userId == uid }
                        } else {
                            val item = ChatJoinRequestItem(
                                userId = uid,
                                chatId = cid,
                                displayName = reqObj.optNullableString("display_name") ?: reqObj.optNullableString("username") ?: "User #$uid",
                                username = reqObj.optNullableString("username").orEmpty(),
                                bio = reqObj.optNullableString("bio").orEmpty(),
                                status = reqStatus,
                                requestedAtMs = reqObj.optLong("requested_at_ms", System.currentTimeMillis()),
                            )
                            listOf(item) + currentReqs.filterNot { it.userId == uid }
                        }
                    } else currentReqs
                    val pendingCount = data.optInt("pending_count", nextReqs.count { it.status == "pending" }).coerceAtLeast(0)
                    cur.copy(
                        joinRequestsByChat = cur.joinRequestsByChat + (cid to nextReqs),
                        chats = cur.chats.map { c ->
                            if (c.id == cid) c.copy(pendingJoinRequestsCount = pendingCount) else c
                        },
                    )
                }
            }
            "community_event", "CommunityEvent" -> {
                val kind = data.optNonNullString("event_kind", data.optNonNullString("kind", "post_updated"))
                val communityId = data.optNullableString("community_id") ?: data.optNullableString("feed_uri")
                val postId = data.optNullableString("post_id") ?: data.optNullableString("uri")
                val ts = data.optLong("timestamp_ms", System.currentTimeMillis())
                billingCommunityController.onCommunityLiveEvent(kind, communityId, postId, ts)
            }
            "UserCreationChanged" -> {
                billingCommunityController.refreshCreations()
            }
            "PublicCatalogChanged" -> {
                billingCommunityController.loadCatalog(_state.value.contentHubState.activeCategory)
            }
            "MiniAppControlStatus" -> {
                val statusText = data.optNonNullString("status_text", "")
                val activeTool = data.optNullableString("active_tool")
                val rawMode = data.optNullableString("mode")?.trim()?.lowercase()
                val mode = rawMode ?: if (statusText.isNotBlank() || !activeTool.isNullOrBlank()) "active" else "idle"
                val appTitle = data.optNonNullString("app_title").ifBlank { _state.value.miniAppPip.appTitle }
                val botUsername = data.optNonNullString("bot_username").ifBlank { _state.value.miniAppPip.botUsername }
                val shortName = data.optNonNullString("short_name").ifBlank { _state.value.miniAppPip.shortName }
                val bannerText = when {
                    mode == "idle" || mode == "closed" -> null
                    statusText.isNotBlank() -> "$appTitle · $statusText"
                    !activeTool.isNullOrBlank() -> "$appTitle · $activeTool"
                    else -> "$appTitle · $mode"
                }
                _state.update { cur ->
                    cur.copy(
                        miniAppPip = cur.miniAppPip.copy(
                            active = mode != "idle" && mode != "closed",
                            botUsername = botUsername,
                            shortName = shortName,
                            appTitle = appTitle,
                            controlMode = mode,
                            statusText = statusText,
                            activeTool = activeTool,
                        ),
                        miniAppControlBanner = bannerText,
                    )
                }
            }
            "MiniAppWebMcpCommand" -> {
                // R6 / AND-GD-04 / AND-GD-05: Route WS WebMCP command through Host-gated event bus (never leak credentials, never drop silently)
                val cmdId = data.optNullableString("command_id")
                    ?: data.optNullableString("request_id")
                    ?: "wmcp-${System.currentTimeMillis()}"
                val toolName = data.optNullableString("tool")
                    ?: data.optNullableString("method")
                    ?: data.optNullableString("action")
                    ?: "status"
                val pluginId = data.optNullableString("plugin_id")
                    ?: data.optNullableString("short_name")
                    ?: _state.value.miniAppPip.shortName
                val summary = "WebMCP · $toolName"
                _state.update { cur ->
                    cur.copy(
                        miniAppPip = cur.miniAppPip.copy(
                            active = true,
                            activeTool = toolName,
                            lastWebMcpCommandId = cmdId,
                            lastWebMcpCommandSummary = summary,
                            statusText = summary,
                        ),
                        miniAppControlBanner = "${cur.miniAppPip.appTitle} · $summary",
                    )
                }
                // Project strictly safe scalar fields to active local MiniApp document via MahayanaHost feature events
                mahayanaHost?.publishFeatureEvent(
                    JSONObject()
                        .put("type", "miniapp.webmcp.command")
                        .put("requestId", cmdId)
                        .put("miniAppId", pluginId)
                        .put("pluginId", pluginId)
                        .put("tool", toolName)
                        .put("status", "dispatched")
                        .put("message", summary),
                )
            }
            "AgentWorkspaceUpdated" -> {
                val cid = chatIdStr ?: "global"
                val key = data.optNullableString("key") ?: data.optNullableString("path") ?: return
                val value = data.optNonNullString("value", data.optNonNullString("summary", ""))
                _state.update { cur ->
                    val prevMap = cur.agentWorkspaceByChat[cid].orEmpty()
                    val nextMap = if (data.optBoolean("deleted", false)) prevMap - key else prevMap + (key to value)
                    cur.copy(agentWorkspaceByChat = cur.agentWorkspaceByChat + (cid to nextMap))
                }
            }
            "AgentFloorChanged" -> {
                val cid = chatIdStr ?: return
                val speaker = data.optNullableString("current_speaker")
                    ?: data.optNullableString("speaker")
                    ?: data.optNullableString("agent_name")
                val queuedCount = data.optInt("queued_count", data.optInt("queue_len", 0)).coerceAtLeast(0)
                val loopHops = data.optInt("loop_hops", data.optInt("hop", 0)).coerceAtLeast(0)
                val maxHops = data.optInt("max_hops", CHANNEL_ASSIGNMENT_LIMIT).coerceAtLeast(1)
                val loopHalted = data.optBoolean("loop_halted", loopHops >= maxHops)
                val awaitingArr = data.optJSONArray("awaiting_replies")
                val awaitingParsed = if (awaitingArr != null) {
                    buildList<AwaitingBotReplyItem> {
                        for (i in 0 until awaitingArr.length()) {
                            val o = awaitingArr.optJSONObject(i) ?: continue
                            val bid = o.optNullableString("bot_id") ?: o.optNullableString("id") ?: "bot-$i"
                            val name = o.optNullableString("bot_name") ?: o.optNullableString("name") ?: bid
                            add(
                                AwaitingBotReplyItem(
                                    botId = bid,
                                    botName = name,
                                    avatarShape = o.optNullableString("avatar_shape"),
                                    avatarColor = o.optNullableString("avatar_color"),
                                    status = AwaitingBotReplyStatus.fromWire(o.optNullableString("status")),
                                    detail = o.optNullableString("detail").orEmpty(),
                                ),
                            )
                        }
                    }
                } else null
                _state.update { cur ->
                    val prev = cur.multiBotFloorByChat[cid] ?: MultiBotFloorState(chatId = cid)
                    val next = prev.copy(
                        currentSpeaker = speaker,
                        queuedCount = queuedCount,
                        loopHops = loopHops,
                        maxHops = maxHops,
                        updatedAtMs = System.currentTimeMillis(),
                        awaitingReplies = awaitingParsed ?: prev.awaitingReplies,
                        loopHalted = loopHalted,
                    )
                    cur.copy(multiBotFloorByChat = cur.multiBotFloorByChat + (cid to next))
                }
            }
            "AgentHandoffEvent" -> {
                val cid = chatIdStr ?: return
                val fromAgent = data.optNullableString("from_agent") ?: data.optNullableString("from")
                val toAgent = data.optNullableString("to_agent") ?: data.optNullableString("to")
                val hop = data.optInt("hop", 1).coerceAtLeast(0)
                val maxHops = data.optInt("max_hops", CHANNEL_ASSIGNMENT_LIMIT).coerceAtLeast(1)
                val loopHalted = data.optBoolean("loop_halted", hop >= maxHops)
                _state.update { cur ->
                    val prev = cur.multiBotFloorByChat[cid] ?: MultiBotFloorState(chatId = cid)
                    val next = prev.copy(
                        currentSpeaker = toAgent ?: prev.currentSpeaker,
                        lastHandoffFrom = fromAgent,
                        lastHandoffTo = toAgent,
                        loopHops = hop,
                        maxHops = maxHops,
                        updatedAtMs = System.currentTimeMillis(),
                        loopHalted = loopHalted,
                    )
                    cur.copy(multiBotFloorByChat = cur.multiBotFloorByChat + (cid to next))
                }
            }
            "CallUpdated", "CodingHostCommand" -> Unit
        }
    }

    internal fun applyIncomingNewMessage(msgJson: JSONObject, chatIdNum: Long, capturedGen: Long? = null) {
        if (capturedGen != null && !generationFence.isCurrent(capturedGen)) return
        val chatIdStr = chatIdNum.toString()
        val myUid = currentServerUserId
        val chatSnapshot = _state.value.chats.firstOrNull { it.id == chatIdStr }
        val parsed = parseServerMessageJson(msgJson, chatIdStr, myUid, chatSnapshot?.readOutboxMaxId ?: 0L) ?: return
        clearDeleteTombstone(chatIdStr, parsed.id)
        chatMessagesEpochFor(chatIdStr).incrementAndGet()
        chatsEpoch.incrementAndGet()

        var chatWasMissing = false
        var applied = false
        _state.update { cur ->
            if (capturedGen != null && !generationFence.isCurrent(capturedGen)) return@update cur
            applied = true
            val existing = cur.messagesByChat[chatIdStr].orEmpty()
            val matchingExisting = existing.firstOrNull {
                it.id == parsed.id || (parsed.clientNonce != null && it.clientNonce == parsed.clientNonce)
            }
            val preservedRawMarkdown = if (
                matchingExisting != null &&
                !matchingExisting.rawMarkdownText.isNullOrBlank() &&
                matchingExisting.text == parsed.text &&
                parsed.rawMarkdownText == parsed.text
            ) {
                matchingExisting.rawMarkdownText
            } else {
                parsed.rawMarkdownText
            }
            val mergedParsed = parsed.copy(
                deliveryState = if (matchingExisting?.deliveryState == "read") "read" else parsed.deliveryState,
                rawMarkdownText = preservedRawMarkdown,
                inlineKeyboard = if (parsed.inlineKeyboard.isNotEmpty()) parsed.inlineKeyboard else matchingExisting?.inlineKeyboard.orEmpty(),
            )
            val deduped = existing.filterNot {
                it.id == mergedParsed.id || (mergedParsed.clientNonce != null && it.clientNonce == mergedParsed.clientNonce)
            } + mergedParsed
            val sortedMsgs = deduped.sortedWith(
                compareBy<TelegramMessageItem> { it.timestampMs }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
            )
            val previewText = parsed.text.ifBlank {
                when (parsed.contentType) {
                    "photo" -> "[图片]"
                    "voice" -> "[语音]"
                    "video", "videoNote" -> "[视频]"
                    "document" -> "[文件] ${parsed.mediaFileName.orEmpty()}".trim()
                    else -> ""
                }
            }.lineSequence().firstOrNull().orEmpty().take(72)

            val isActiveChat = cur.activeChatId == chatIdStr && cur.subScreen == TelegramSubScreen.CHAT
            val missing = cur.chats.none { it.id == chatIdStr }
            chatWasMissing = missing
            val updatedChats = if (missing) {
                val provisionalTitle = msgJson.optNullableString("chat_title")
                    ?: msgJson.optNullableString("chatTitle")
                    ?: parsed.senderName.takeIf { it.isNotBlank() && it != "对方" && it != "我" }
                    ?: "会话 #$chatIdStr"
                val isProvisionalBot = msgJson.optBoolean("is_bot", false) ||
                    msgJson.optInt("chat_type", -1) == 4 ||
                    cur.fabushiBots.any { b -> parsed.senderId.toLongOrNull()?.let { it == b.botUserId } == true }
                val provisionalChat = TelegramChatItem(
                    id = chatIdStr,
                    title = provisionalTitle,
                    subtitle = "",
                    preview = previewText,
                    time = parsed.time,
                    kind = resolveConversationKind(msgJson),
                    isBot = isProvisionalBot,
                    unreadCount = if (!parsed.outgoing && !isActiveChat) 1 else 0,
                    lastMessageAtMs = parsed.timestampMs,
                    lastMessageOutgoing = parsed.outgoing,
                    lastDeliveryState = parsed.deliveryState,
                    peerUserId = parsed.senderId.toLongOrNull()?.takeIf { !parsed.outgoing },
                )
                listOf(provisionalChat) + cur.chats
            } else {
                cur.chats.map { c ->
                    if (c.id == chatIdStr) {
                        c.copy(
                            preview = previewText,
                            time = parsed.time,
                            lastMessageAtMs = maxOf(c.lastMessageAtMs, parsed.timestampMs),
                            lastMessageOutgoing = parsed.outgoing,
                            lastDeliveryState = parsed.deliveryState,
                            unreadCount = if (!parsed.outgoing && !isActiveChat) c.unreadCount + 1 else c.unreadCount,
                        )
                    } else c
                }
            }
            val nextTraces = parsed.turnTrace?.let { cur.turnTracesByMessage + (parsed.id to it) } ?: cur.turnTracesByMessage
            val nextAsks = parsed.askUiBlock?.let { cur.askUiBlocksByMessage + (parsed.id to it) } ?: cur.askUiBlocksByMessage
            val nextSearch = refreshInChatSearchForMessages(cur, chatIdStr, sortedMsgs)

            cur.copy(
                messagesByChat = cur.messagesByChat + (chatIdStr to sortedMsgs),
                chats = sortTelegramChats(updatedChats),
                turnTracesByMessage = nextTraces,
                askUiBlocksByMessage = nextAsks,
                inChatSearchState = nextSearch,
            )
        }
        if (!applied) return
        cacheMessageJsonAsync(chatIdNum, msgJson, capturedGen ?: generationFence.currentGeneration)
        parsed.planCard?.let { plan ->
            agentResilienceController.upsertChatPlan(chatIdStr, plan)
        }
        if (chatWasMissing && _state.value.isAuthenticated) {
            val refreshGen = capturedGen ?: generationFence.currentGeneration
            val capturedEpochForMissing = chatsEpoch.get()
            viewModelScope.launch {
                val serverChats = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.listChats").getOrNull()?.let(::parseServerChats).orEmpty()
                }
                if (!generationFence.isCurrent(refreshGen) || serverChats.isEmpty()) return@launch
                _state.update { cur ->
                    if (!generationFence.isCurrent(refreshGen)) return@update cur
                    val serverMeta = serverChats.firstOrNull { it.id == chatIdStr }
                    if (serverMeta != null) {
                        val patchedChats = cur.chats.map { existing ->
                            if (existing.id == chatIdStr) {
                                val keepNewerWs = existing.lastMessageAtMs >= serverMeta.lastMessageAtMs
                                val isActiveChat = cur.activeChatId == chatIdStr && cur.subScreen == TelegramSubScreen.CHAT
                                existing.copy(
                                    title = serverMeta.title.ifBlank { existing.title },
                                    subtitle = serverMeta.subtitle.ifBlank { existing.subtitle },
                                    username = serverMeta.username ?: existing.username,
                                    kind = serverMeta.kind,
                                    isBot = serverMeta.isBot || existing.isBot,
                                    avatarShape = serverMeta.avatarShape ?: existing.avatarShape,
                                    avatarColor = serverMeta.avatarColor ?: existing.avatarColor,
                                    avatarExpression = serverMeta.avatarExpression ?: existing.avatarExpression,
                                    peerUserId = serverMeta.peerUserId ?: existing.peerUserId,
                                    preview = if (keepNewerWs && existing.preview.isNotBlank()) existing.preview else serverMeta.preview.ifBlank { existing.preview },
                                    time = if (keepNewerWs && existing.time.isNotBlank()) existing.time else serverMeta.time.ifBlank { existing.time },
                                    lastMessageAtMs = maxOf(existing.lastMessageAtMs, serverMeta.lastMessageAtMs),
                                    unreadCount = if (isActiveChat) 0 else maxOf(existing.unreadCount, serverMeta.unreadCount),
                                )
                            } else existing
                        }
                        cur.copy(chats = sortTelegramChats(syncFabushiBotsToChats(patchedChats, cur.fabushiBots)))
                    } else {
                        val merged = mergeServerChats(cur.chats, serverChats, capturedEpochForMissing).toMutableList()
                        if (merged.none { it.id == chatIdStr }) {
                            cur.chats.firstOrNull { it.id == chatIdStr }?.let { merged.add(0, it) }
                        }
                        cur.copy(chats = sortTelegramChats(syncFabushiBotsToChats(merged, cur.fabushiBots)))
                    }
                }
            }
        }
    }

    private fun applyReadOutbox(chatId: String, maxId: Long) {
        if (maxId <= 0L) return
        _state.update { cur ->
            val msgs = cur.messagesByChat[chatId]?.map { m ->
                val mid = m.id.toLongOrNull()
                if (m.outgoing && mid != null && mid <= maxId && m.deliveryState != "failed") {
                    m.copy(deliveryState = "read")
                } else m
            }
            val updatedChats = cur.chats.map { c ->
                if (c.id == chatId) {
                    val nextMax = maxOf(c.readOutboxMaxId, maxId)
                    val lastMsg = msgs?.lastOrNull()
                    c.copy(
                        readOutboxMaxId = nextMax,
                        lastDeliveryState = if (lastMsg?.outgoing == true && lastMsg.deliveryState == "read") "read" else c.lastDeliveryState,
                    )
                } else c
            }
            cur.copy(
                chats = updatedChats,
                messagesByChat = if (msgs != null) cur.messagesByChat + (chatId to msgs) else cur.messagesByChat,
            )
        }
    }

    private fun disconnectServerWebSocket(clearIntent: Boolean = true) {
        val active: WebSocket?
        synchronized(wsLifecycleLock) {
            if (clearIntent) {
                wsShouldReconnect = false
                wsEndpoint = null
                wsToken = null
            }
            wsReconnectJob?.cancel()
            wsReconnectJob = null
            wsHeartbeatJob?.cancel()
            wsHeartbeatJob = null
            if (clearIntent) {
                wsFallbackPollJob?.cancel()
                wsFallbackPollJob = null
            }
            active = serverWebSocket
            serverWebSocket = null
        }
        runCatching { active?.close(1000, "client_disconnect") }
        if (clearIntent) {
            streamStartMsByChat.clear()
            _state.update { cur ->
                cur.copy(
                    serverWsConnected = false,
                    streamingRevealOverlayByMessage = emptyMap(),
                    streamingHudByChat = cur.streamingHudByChat.mapValues { (_, v) -> v.copy(active = false) },
                )
            }
        }
    }

    // ------------------------------------------------------------------------
    // JSON Parsers & Merge Helpers (Zero Fake Data, Media-Only Preserved)
    // ------------------------------------------------------------------------

    private fun parseServerChats(resp: JSONObject?): List<TelegramChatItem> {
        val arr = resp?.optJSONArray("chats") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                parseServerChatObject(c)?.let(::add)
            }
        }
    }

    private fun parseClientNonceValue(obj: JSONObject?): String? {
        if (obj == null || !obj.has("client_nonce") || obj.isNull("client_nonce")) return null
        return when (val raw = obj.opt("client_nonce")) {
            is Number -> raw.toLong().takeIf { it > 0L }?.toString()
            is String -> raw.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            else -> null
        }
    }

    internal fun parseServerChatObject(c: JSONObject): TelegramChatItem? {
        val id = c.optLong("chat_id").takeIf { it != 0L }?.toString()
            ?: c.optLong("id").takeIf { it != 0L }?.toString()
            ?: c.optNonNullString("chat_id").ifBlank { c.optNonNullString("id") }.ifBlank { return null }

        val title = c.optNonNullString("title")
            .ifBlank { c.optNonNullString("peer_display_name") }
            .ifBlank { c.optNonNullString("peer_name") }
            .ifBlank { c.optNonNullString("username") }
            .ifBlank { "会话 #$id" }

        val kind = resolveConversationKind(c)
        val isBot = c.optBoolean("is_bot", false) ||
            c.optInt("chat_type", -1) == 4 ||
            c.optNonNullString("kind").lowercase(Locale.ROOT).contains("bot")
        val lastMsgObj = c.optJSONObject("last_message")
        val lastMsgStr = if (lastMsgObj == null) {
            (c.opt("last_message") as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        } else null
        val preview = c.optNonNullString("last_message_text")
            .ifBlank { lastMsgObj?.let(::extractMessageText).orEmpty() }
            .ifBlank { lastMsgStr.orEmpty() }
            .ifBlank { c.optNonNullString("preview") }

        val tsMs = c.optLong("last_message_date_ms").takeIf { it > 0L }
            ?: c.optLong("last_message_at_ms").takeIf { it > 0L }
            ?: lastMsgObj?.optLong("date_ms")?.takeIf { it > 0L }
            ?: c.optLong("updated_at_ms").takeIf { it > 0L }
            ?: 0L

        val pinnedMsgId = c.optLong("pinned_message_id").takeIf { it > 0L }?.toString()
        val isSecret = kind == ConversationKind.SECRET || c.optBoolean("is_secret_chat", false)
        val draftText = if (isSecret) "" else c.optJSONObject("draft")?.optNonNullString("text").orEmpty()
        if (draftText.isNotBlank()) {
            chatsWithServerDraft.add(id)
        }
        val peerUsername = c.optNonNullString("peer_username").ifBlank { c.optNonNullString("username") }.ifBlank { null }
        val pts = c.optLong("pts", 0L)
        id.toLongOrNull()?.let { cid -> if (pts > 0L) chatPtsMap[cid] = maxOf(chatPtsMap[cid] ?: 0L, pts) }
        val secretState = c.optNullableString("secret_chat_state")
            ?: c.optJSONObject("secret_chat")?.optNullableString("state")
            ?: if (isSecret) "active" else null
        val secretFp = c.optNullableString("key_fingerprint")
            ?: c.optNullableString("secret_chat_fingerprint")
            ?: c.optJSONObject("secret_chat")?.optNullableString("key_fingerprint")
        val noForwards = isSecret ||
            c.optBoolean("no_forwards", false) ||
            c.optBoolean("has_protected_content", false) ||
            c.optBoolean("noforwards", false)

        return TelegramChatItem(
            id = id,
            title = title,
            subtitle = c.optNonNullString("about").ifBlank {
                peerUsername?.let { "@${it.trimStart('@')}" } ?: kind.label
            },
            preview = preview,
            time = if (tsMs > 0L) nowTimeLabel(tsMs) else "",
            kind = kind,
            unreadCount = c.optInt("unread_count", 0),
            isPinned = c.optBoolean("is_pinned", false),
            isMuted = c.optBoolean("is_muted", false),
            isArchived = c.optBoolean("is_archived", false),
            markedUnread = c.optBoolean("marked_unread", false),
            isBot = isBot,
            isForum = c.optBoolean("is_forum", false),
            isSecretChat = isSecret,
            secretFingerprintSeed = secretFp ?: id,
            online = c.optBoolean("online", false),
            memberCount = c.optInt("member_count", 0),
            subscriberCount = if (kind == ConversationKind.CHANNEL) c.optInt("member_count", 0) else 0,
            ttlSeconds = c.optInt("message_ttl_seconds", 0),
            lastDeliveryState = "",
            lastMessageAtMs = tsMs,
            pts = pts,
            readInboxMaxId = c.optLong("read_inbox_max_id", 0L),
            readOutboxMaxId = c.optLong("read_outbox_max_id", 0L),
            muteUntilMs = if (c.has("mute_until_ms") && !c.isNull("mute_until_ms")) c.optLong("mute_until_ms") else null,
            peerUserId = c.optLong("peer_user_id").takeIf { it > 0L },
            peerBio = c.optNonNullString("peer_bio").ifBlank { null },
            draftText = draftText,
            pinnedMessageIds = if (pinnedMsgId != null) listOf(pinnedMsgId) else emptyList(),
            username = peerUsername?.let { "@${it.trimStart('@')}" },
            avatarShape = c.optNullableString("avatar_shape")
                ?: c.optNullableString("avatarShape")
                ?: c.optNullableString("peer_avatar_shape")
                ?: c.optNullableString("peerAvatarShape"),
            avatarColor = c.optNullableString("avatar_color")
                ?: c.optNullableString("avatarColor")
                ?: c.optNullableString("peer_avatar_color")
                ?: c.optNullableString("peerAvatarColor"),
            avatarExpression = c.optNullableString("avatar_expression")
                ?: c.optNullableString("avatarExpression")
                ?: loadPersistedBotAvatarExpression(
                    c.optLong("peer_user_id").takeIf { it > 0L }?.toString(),
                    peerUsername,
                ),
            secretChatState = secretState,
            secretChatFingerprint = secretFp,
            noForwards = noForwards,
            activeGroupCallParticipants = c.optInt("active_group_call_participants", 0).coerceAtLeast(0),
            pendingJoinRequestsCount = c.optInt("pending_join_requests_count", 0).coerceAtLeast(0),
        )
    }

    internal fun resolveConversationKind(c: JSONObject): ConversationKind {
        if (c.optBoolean("is_secret_chat", false)) return ConversationKind.SECRET
        if (c.optBoolean("is_channel", false)) return ConversationKind.CHANNEL
        if (c.optBoolean("is_group", false)) return ConversationKind.GROUP
        val kindStr = c.optNonNullString("kind").lowercase(Locale.ROOT)
        if (kindStr.isNotBlank()) {
            return when {
                kindStr.contains("channel") -> ConversationKind.CHANNEL
                kindStr.contains("group") -> ConversationKind.GROUP
                kindStr.contains("secret") -> ConversationKind.SECRET
                kindStr.contains("saved") -> ConversationKind.SAVED_MESSAGES
                else -> ConversationKind.DIRECT
            }
        }
        // Canonical gpui_telegram_server chat_type enum: 0=direct, 1=group, 2=supergroup, 3=channel, 4=bot
        val ctInt = c.optInt("chat_type", -1)
        return when (ctInt) {
            1, 2 -> ConversationKind.GROUP
            3 -> ConversationKind.CHANNEL
            0, 4 -> ConversationKind.DIRECT
            5 -> ConversationKind.SAVED_MESSAGES
            else -> {
                val ctStr = c.optNonNullString("chat_type").lowercase(Locale.ROOT)
                when {
                    ctStr.contains("channel") -> ConversationKind.CHANNEL
                    ctStr.contains("group") -> ConversationKind.GROUP
                    ctStr.contains("secret") -> ConversationKind.SECRET
                    ctStr.contains("saved") -> ConversationKind.SAVED_MESSAGES
                    else -> ConversationKind.DIRECT
                }
            }
        }
    }

    /**
     * Anti-Flicker Reconciliation Rule 3 & 5:
     * NEVER bitwise-OR `remote.isPinned || local.isPinned`.
     * Protect in-flight toggles (`inFlightPinChats`, `inFlightMuteChats`, `inFlightArchiveChats`, `inFlightMessagePins`)
     * and preserve live `typingLabel` / `botExecutionState` / `botActivityDetail`.
     */
    private fun mergeServerChats(
        existing: List<TelegramChatItem>,
        serverChats: List<TelegramChatItem>,
        capturedChatsEpoch: Long? = null,
    ): List<TelegramChatItem> {
        val existingMap = existing.associateBy { it.id }
        val byId = LinkedHashMap<String, TelegramChatItem>()
        serverChats.forEach { remote ->
            val prev = existingMap[remote.id]
            val resolvedPinned = inFlightPinChats[remote.id]?.second ?: remote.isPinned
            val resolvedMuted = inFlightMuteChats[remote.id]?.second ?: remote.isMuted
            val resolvedArchived = inFlightArchiveChats[remote.id]?.second ?: remote.isArchived
            val inFlightPins = inFlightMessagePins[remote.id]?.second
            val resolvedPins = when {
                inFlightPins != null -> inFlightPins.toList()
                remote.pinnedMessageIds.isEmpty() -> emptyList()
                remote.pinnedMessageIds.size == 1 && prev != null && remote.pinnedMessageIds.first() in prev.pinnedMessageIds -> prev.pinnedMessageIds
                else -> remote.pinnedMessageIds
            }
            val ttlMutEpoch = chatTtlMutationEpoch[remote.id] ?: 0L
            val resolvedTtl = if (capturedChatsEpoch != null && prev != null && ttlMutEpoch > capturedChatsEpoch) {
                prev.ttlSeconds
            } else {
                remote.ttlSeconds
            }
            byId[remote.id] = remote.copy(
                isPinned = resolvedPinned,
                isMuted = resolvedMuted,
                muteUntilMs = if (resolvedMuted) remote.muteUntilMs else null,
                isArchived = resolvedArchived,
                pinnedMessageIds = resolvedPins,
                ttlSeconds = resolvedTtl,
                typingLabel = prev?.typingLabel,
                botExecutionState = prev?.botExecutionState ?: remote.botExecutionState,
                botActivityDetail = prev?.botActivityDetail ?: remote.botActivityDetail,
                avatarShape = prev?.avatarShape ?: remote.avatarShape,
                avatarColor = prev?.avatarColor ?: remote.avatarColor,
                avatarExpression = prev?.avatarExpression ?: remote.avatarExpression,
                hasMoreHistory = prev?.hasMoreHistory ?: remote.hasMoreHistory,
                draftText = remote.draftText.ifEmpty { prev?.draftText.orEmpty() },
            )
        }
        // Keep non-numeric local-only chats (e.g., E2EE secret chats)
        existing.forEach { local ->
            if (!byId.containsKey(local.id) && local.id.toLongOrNull() == null) {
                byId[local.id] = local
            }
        }
        return byId.values.toList()
    }

    internal fun parseServerMessageJson(
        m: JSONObject,
        chatId: String,
        myUid: Long?,
        readOutboxMaxId: Long,
    ): TelegramMessageItem? {
        val idNum = m.optLong("id").takeIf { it > 0L } ?: m.optLong("message_id").takeIf { it > 0L }
        val idStr = idNum?.toString() ?: m.optNonNullString("id").ifBlank { m.optNonNullString("message_id") }.ifBlank { return null }

        val contentObj = m.optJSONObject("content")
        val contentData = contentObj?.optJSONObject("data")
        val contentType = inferContentType(m, contentObj)
        // K-F22: NEVER drop media-only messages where rawText is blank!
        val rawText = extractMessageText(m)
        val (plain, ents) = if (rawText.isNotEmpty()) {
            TelegramEntitiesEngine.parseMarkdownAndAutoEntities(rawText)
        } else "" to emptyList()

        val senderIdNum = m.optLong("sender_id", -1L)
        val isOutgoing = (myUid != null && senderIdNum == myUid) || m.optBoolean("is_outgoing", false)
        val senderName = m.optNonNullString("sender_name").ifBlank {
            if (isOutgoing) {
                _state.value.activeAccount?.displayName ?: "我"
            } else {
                val stateSnap = _state.value
                val matchedBot = if (senderIdNum > 0L) {
                    stateSnap.fabushiBots.firstOrNull { it.botUserId == senderIdNum }
                } else null
                val matchedChat = stateSnap.chats.firstOrNull { it.id == chatId }
                matchedBot?.displayName?.takeIf { it.isNotBlank() }
                    ?: matchedChat?.takeIf { it.isBot || it.kind == ConversationKind.DIRECT }?.title?.takeIf { it.isNotBlank() }
                    ?: "对方"
            }
        }

        val tsMs = parseTimestampMs(m)
        val deliveryState = when {
            !isOutgoing -> "sent"
            idNum != null && readOutboxMaxId > 0L && idNum <= readOutboxMaxId -> "read"
            else -> m.optNonNullString("status").ifBlank { "sent" }
        }

        val replyToObj = m.optJSONObject("reply_to")
        val replyToInfoObj = m.optJSONObject("reply_to_info")
        val replyId = replyToObj?.optLong("reply_to_msg_id")?.takeIf { it > 0L }?.toString()
            ?: replyToObj?.optLong("message_id")?.takeIf { it > 0L }?.toString()
            ?: m.optLong("reply_to").takeIf { it > 0L }?.toString()
            ?: m.optLong("reply_to_msg_id").takeIf { it > 0L }?.toString()
            ?: m.optLong("reply_to_id").takeIf { it > 0L }?.toString()
            ?: replyToInfoObj?.optLong("reply_to_msg_id")?.takeIf { it > 0L }?.toString()
            ?: replyToInfoObj?.optLong("message_id")?.takeIf { it > 0L }?.toString()
        val replyHeader = replyId?.let { rid ->
            val info = replyToInfoObj ?: replyToObj
            TelegramReplyHeader(
                replyToMessageId = rid,
                senderName = info?.optNonNullString("sender_name").orEmpty(),
                quoteText = info?.optNonNullString("quote_text").orEmpty().ifBlank { info?.optNonNullString("text").orEmpty() },
            )
        }

        val fwdObj = m.optJSONObject("forward_info")
        val fwdHeader = fwdObj?.let {
            TelegramForwardHeader(
                originName = it.optNonNullString("from_name").ifBlank { it.optNonNullString("origin_name", "转发消息") },
            )
        }

        val reactions = m.optJSONArray("reactions")?.let(::parseReactionsArray).orEmpty()
        val inlineKeyboard = parseInlineKeyboard(m.optJSONArray("inline_keyboard") ?: m.optJSONArray("bot_keyboard")) ?: emptyList()

        val pollObj = m.optJSONObject("poll") ?: contentData?.takeIf { contentType == "poll" }
        val poll = parsePollObject(pollObj)
        val pollId = pollObj?.optLong("poll_id")?.takeIf { it > 0L }?.toString()
            ?: pollObj?.optNullableString("poll_id")
            ?: pollObj?.optNullableString("id")
            ?: pollObj?.optLong("id")?.takeIf { it > 0L }?.toString()

        val mediaBlobId = m.optNullableString("media_id")
            ?: m.optNullableString("file_id")
            ?: contentData?.optNullableString("file_id")
            ?: contentObj?.optNullableString("file_id")
        val mediaFileName = m.optNullableString("filename")
            ?: m.optNullableString("file_name")
            ?: contentData?.optNullableString("file_name")
            ?: contentObj?.optNullableString("file_name")
        val mediaMimeType = m.optNullableString("mime_type")
            ?: contentData?.optNullableString("mime_type")
            ?: contentObj?.optNullableString("mime_type")
        val mediaSizeBytes = m.optInt("size_bytes", contentData?.optInt("size_bytes", 0) ?: 0)
        val durationSec = m.optInt(
            "duration_seconds",
            contentData?.optInt("duration_seconds", contentData.optInt("duration", 0)) ?: 0,
        )
        val thumbUrl = m.optNullableString("thumbnail_data_url")
            ?: contentData?.optNullableString("thumbnail_data_url")
        val waveformArr = m.optJSONArray("waveform_bars")
            ?: contentData?.optJSONArray("waveform_bars")
            ?: contentData?.optJSONArray("waveform")
            ?: m.optJSONArray("waveform")
        val waveformB64 = m.optNullableString("waveform_base64")
            ?: (m.opt("waveform") as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            ?: contentData?.optNullableString("waveform_base64")
            ?: (contentData?.opt("waveform") as? String)?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        val waveformBars = when {
            waveformArr != null && waveformArr.length() > 0 -> buildList {
                for (i in 0 until waveformArr.length()) {
                    add(waveformArr.optInt(i, 0).coerceIn(0, TelegramWaveformCodec.MAX_BAR_VALUE))
                }
            }
            !waveformB64.isNullOrBlank() -> TelegramWaveformCodec.decodeBase64(waveformB64)
            else -> emptyList()
        }
        val toolCallsJson = m.optNullableString("tool_calls_json")
            ?: m.optNullableString("toolCallsJson")
            ?: m.optJSONArray("tool_calls")?.toString()
            ?: contentData?.optNullableString("tool_calls_json")
        val reasoning = m.optNullableString("reasoning")
            ?: contentData?.optNullableString("reasoning")

        val planObj = (if (!m.isNull("chat_plan")) m.optJSONObject("chat_plan") else null)
            ?: (if (!m.isNull("chatPlan")) m.optJSONObject("chatPlan") else null)
            ?: contentData?.let { cd -> if (!cd.isNull("chat_plan")) cd.optJSONObject("chat_plan") else null }
            ?: contentData?.let { cd -> if (!cd.isNull("chatPlan")) cd.optJSONObject("chatPlan") else null }
        val parsedPlanCard = AgentPayloadParsers.parseChatPlanJson(planObj, chatId)

        val traceObj = (if (!m.isNull("turn_trace")) m.optJSONObject("turn_trace") else null)
            ?: (if (!m.isNull("turnTrace")) m.optJSONObject("turnTrace") else null)
            ?: contentData?.let { cd -> if (!cd.isNull("turn_trace")) cd.optJSONObject("turn_trace") else null }
            ?: contentData?.let { cd -> if (!cd.isNull("turnTrace")) cd.optJSONObject("turnTrace") else null }
        val parsedTurnTrace = AgentPayloadParsers.parseTurnTraceJson(traceObj, idStr, senderName)

        val askUiObj = (if (!m.isNull("ask_ui")) m.optJSONObject("ask_ui") else null)
            ?: (if (!m.isNull("askUi")) m.optJSONObject("askUi") else null)
            ?: (if (!m.isNull("askUiBlock")) m.optJSONObject("askUiBlock") else null)
            ?: (if (!m.isNull("ui_block")) m.optJSONObject("ui_block") else null)
            ?: contentData?.let { cd -> if (!cd.isNull("ask_ui")) cd.optJSONObject("ask_ui") else null }
            ?: contentData?.let { cd -> if (!cd.isNull("askUiBlock")) cd.optJSONObject("askUiBlock") else null }
        val parsedAskUi = AgentPayloadParsers.parseAskUiBlockJson(askUiObj)

        val clientNonce = parseClientNonceValue(m)
        val isEdited = m.optBoolean("is_edited", false) ||
            m.optLong("edit_date", 0L) > 0L ||
            (!m.isNull("edit_date") && m.optNonNullString("edit_date").let { it.isNotBlank() && it != "0" }) ||
            m.optLong("edited_at_ms", 0L) > 0L
        val ttlSec = m.optInt("ttl_seconds", 0).takeIf { it > 0 }

        val latitude = if (contentType == "location" && contentData != null && contentData.has("latitude") && !contentData.isNull("latitude")) {
            contentData.optDouble("latitude").takeIf { !it.isNaN() }
        } else null
        val longitude = if (contentType == "location" && contentData != null && contentData.has("longitude") && !contentData.isNull("longitude")) {
            contentData.optDouble("longitude").takeIf { !it.isNaN() }
        } else null
        val venueTitle = if (contentType == "location") contentData?.optNullableString("title") else null
        val contactName = if (contentType == "contact") {
            val fn = contentData?.optNullableString("first_name")
            val ln = contentData?.optNullableString("last_name")
            val combined = listOfNotNull(fn, ln).joinToString(" ").trim().takeIf { it.isNotEmpty() }
            combined ?: contentData?.optNullableString("display_name") ?: contentData?.optNullableString("name")
        } else null
        val contactPhone = if (contentType == "contact") {
            contentData?.optNullableString("phone_number") ?: contentData?.optNullableString("phone")
        } else null

        val mediaGroupId = m.optMediaGroupId() ?: contentData?.optMediaGroupId() ?: contentObj?.optMediaGroupId()

        // R5: Extract explicit media caption on Document/Audio/Photo/Video; NEVER substitute filename as caption
        val explicitCaption = m.optNullableString("caption")
            ?: contentData?.optNullableString("caption")
            ?: contentObj?.optNullableString("caption")
            ?: contentData?.optJSONObject("caption")?.optNullableString("text")
        val resolvedMediaCaption = explicitCaption?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (contentType in setOf("photo", "video", "document", "audio") && rawText.isNotBlank() && rawText != mediaFileName) {
                rawText
            } else null

        val todoObj = m.optJSONObject("todo")
            ?: contentData?.takeIf { contentType == "todo" || it.has("items") }
        val parsedTodoItems = parseTodoItems(todoObj?.optJSONArray("items") ?: m.optJSONArray("todo_items"))
        val parsedTodoTitle = todoObj?.optNullableString("title")

        val htmlWidgetObj = m.optJSONObject("html_widget")
            ?: m.optJSONObject("htmlWidget")
            ?: contentData?.takeIf { contentType == "html_widget" }
        val htmlWidgetUrl = htmlWidgetObj?.optNullableString("url")
            ?: htmlWidgetObj?.optNullableString("widget_url")
            ?: m.optNullableString("html_widget_url")
        val htmlWidgetTitle = htmlWidgetObj?.optNullableString("title") ?: m.optNullableString("html_widget_title")
        val htmlWidgetHeightPx = htmlWidgetObj?.optInt("height_px", htmlWidgetObj.optInt("height", 0))
            ?.takeIf { it > 0 }

        val webPageObj = m.optJSONObject("web_page")
            ?: m.optJSONObject("webpage")
            ?: m.optJSONObject("webpage_preview")
            ?: m.optJSONObject("web_page_preview")
            ?: contentData?.optJSONObject("web_page")
        val parsedWebPage = parseWebPagePreview(webPageObj)

        val mediaSpoiler = m.optBoolean("media_spoiler", false) ||
            m.optBoolean("has_media_spoiler", false) ||
            (contentData?.optBoolean("has_spoiler", false) == true)
        val invertCaption = m.optBoolean("invert_caption", false) ||
            m.optBoolean("invert_media", false) ||
            (contentData?.optBoolean("invert_caption", false) == true)
        val expiresAtMs = m.optLong("expires_at_ms", 0L).takeIf { it > 0L }
            ?: m.optLong("self_destruct_at_ms", 0L).takeIf { it > 0L }
        val effectId = m.optLong("effect_id", 0L).takeIf { it > 0L }

        return TelegramMessageItem(
            id = idStr,
            conversationId = chatId,
            senderId = if (senderIdNum > 0L) senderIdNum.toString() else senderName,
            senderName = senderName,
            text = plain,
            rawMarkdownText = rawText.takeIf { it.isNotEmpty() },
            entities = ents,
            contentType = contentType,
            outgoing = isOutgoing,
            time = nowTimeLabel(tsMs),
            timestampMs = tsMs,
            deliveryState = deliveryState,
            edited = isEdited,
            pinned = m.optBoolean("pinned", false) || m.optBoolean("is_pinned", false),
            ttlSeconds = ttlSec,
            replyHeader = replyHeader,
            forwardHeader = fwdHeader,
            reactions = reactions,
            inlineKeyboard = inlineKeyboard,
            poll = poll,
            pollId = pollId,
            waveformBars = waveformBars,
            durationSeconds = durationSec,
            mediaFileName = mediaFileName,
            mediaBlobId = mediaBlobId,
            mediaMimeType = mediaMimeType,
            mediaSizeBytes = mediaSizeBytes,
            mediaThumbnailDataUrl = thumbUrl,
            latitude = latitude,
            longitude = longitude,
            venueTitle = venueTitle,
            contactName = contactName,
            contactPhone = contactPhone,
            clientNonce = clientNonce,
            planCard = parsedPlanCard,
            turnTrace = parsedTurnTrace,
            askUiBlock = parsedAskUi,
            toolCallsJson = toolCallsJson,
            reasoning = reasoning,
            mediaGroupId = mediaGroupId,
            mediaCaption = resolvedMediaCaption,
            todoItems = parsedTodoItems,
            todoTitle = parsedTodoTitle,
            htmlWidgetUrl = htmlWidgetUrl,
            htmlWidgetTitle = htmlWidgetTitle,
            htmlWidgetHeightPx = htmlWidgetHeightPx,
            webPagePreview = parsedWebPage,
            mediaSpoiler = mediaSpoiler,
            invertCaption = invertCaption,
            expiresAtMs = expiresAtMs,
            effectId = effectId,
        )
    }

    internal fun parseTodoItems(arr: JSONArray?): List<TelegramTodoItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNullableString("id")
                    ?: o.optLong("id", 0L).takeIf { it > 0L }?.toString()
                    ?: "todo-$i"
                val text = o.optNonNullString("text", o.optNonNullString("title"))
                if (text.isBlank()) continue
                add(
                    TelegramTodoItem(
                        id = id,
                        text = text,
                        completed = o.optBoolean("completed", o.optBoolean("done", false)),
                        completedBy = o.optNullableString("completed_by") ?: o.optNullableString("completedBy"),
                        completedAtMs = o.optLong("completed_at_ms", 0L).takeIf { it > 0L },
                    ),
                )
            }
        }
    }

    internal fun parseWebPagePreview(obj: JSONObject?): TelegramWebPagePreview? {
        if (obj == null) return null
        val url = obj.optNullableString("url") ?: return null
        return TelegramWebPagePreview(
            url = url,
            displayUrl = obj.optNonNullString("display_url", obj.optNonNullString("displayUrl", url)),
            siteName = obj.optNonNullString("site_name", obj.optNonNullString("siteName", "")),
            title = obj.optNonNullString("title", ""),
            description = obj.optNonNullString("description", ""),
            imageUrl = obj.optNullableString("image_url") ?: obj.optNullableString("imageUrl") ?: obj.optNullableString("photo_url"),
        )
    }

    private fun JSONObject.optMediaGroupId(): String? {
        for (key in listOf("media_group_id", "mediaGroupId", "grouped_id")) {
            if (!has(key) || isNull(key)) continue
            val raw = opt(key) ?: continue
            when (raw) {
                is Number -> {
                    val num = raw.toLong()
                    if (num > 0L) return num.toString()
                }
                is String -> {
                    val s = raw.trim()
                    if (s.isNotEmpty() && !s.equals("null", ignoreCase = true) && s != "0") {
                        val asLong = s.toLongOrNull()
                        if (asLong == null || asLong > 0L) return s
                    }
                }
            }
        }
        return null
    }

    internal fun extractMessageText(m: JSONObject): String {
        val direct = m.optNonNullString("text", "")
        if (direct.isNotEmpty()) return direct
        val directCaption = m.optNonNullString("caption", "")
        if (directCaption.isNotEmpty()) return directCaption
        val contentObj = m.optJSONObject("content")
        if (contentObj != null) {
            val data = contentObj.optJSONObject("data")
            if (data != null) {
                val rawDataText = data.opt("text")
                when (rawDataText) {
                    is String -> if (rawDataText.isNotEmpty()) return rawDataText
                    is JSONObject -> {
                        val formatted = rawDataText.optNonNullString("text")
                        if (formatted.isNotEmpty()) return formatted
                    }
                }
                val dataCaption = data.optNonNullString("caption")
                if (dataCaption.isNotEmpty()) return dataCaption
            }
            val caption = contentObj.optNonNullString("caption")
            if (caption.isNotEmpty()) return caption
            val contentText = contentObj.optNonNullString("text")
            if (contentText.isNotEmpty()) return contentText
        }
        val contentStr = m.opt("content") as? String
        if (!contentStr.isNullOrEmpty()) return contentStr
        return ""
    }

    private fun inferContentType(m: JSONObject, contentObj: JSONObject?): String {
        val explicit = m.optNonNullString("content_type", "").lowercase(Locale.ROOT)
        if (explicit.isNotBlank()) return if (explicit == "video_note") "videoNote" else explicit
        val fromContent = contentObj?.optNonNullString("type", "")?.lowercase(Locale.ROOT).orEmpty()
        val contentData = contentObj?.optJSONObject("data")
        return when (fromContent) {
            "photo", "image" -> "photo"
            "voice", "voice_note" -> "voice"
            "video", "animation", "gif" -> "video"
            "video_note", "videonote" -> "videoNote"
            "audio" -> "audio"
            "document", "file" -> "document"
            "media" -> {
                val mime = contentData?.optNonNullString("mime_type", "")
                    ?.ifBlank { m.optNonNullString("mime_type", "") }
                    .orEmpty()
                    .lowercase(Locale.ROOT)
                when {
                    mime.startsWith("image/") -> "photo"
                    mime.startsWith("video/") -> "video"
                    mime.startsWith("audio/") -> "voice"
                    else -> "document"
                }
            }
            "sticker" -> "sticker"
            "poll" -> "poll"
            "todo", "checklist" -> "todo"
            "html_widget", "widget" -> "html_widget"
            "location", "venue", "live_location", "livelocation" -> "location"
            "contact" -> "contact"
            "service" -> "service"
            else -> {
                if (m.has("poll") && !m.isNull("poll")) "poll"
                else if (m.has("todo") && !m.isNull("todo")) "todo"
                else if (m.has("html_widget") && !m.isNull("html_widget")) "html_widget"
                else if (
                    m.optNonNullString("media_id").isNotBlank() ||
                    m.optNonNullString("file_id").isNotBlank() ||
                    contentData?.optNonNullString("file_id").orEmpty().isNotBlank()
                ) {
                    val mime = m.optNonNullString("mime_type", "")
                        .ifBlank { contentData?.optNonNullString("mime_type", "").orEmpty() }
                        .lowercase(Locale.ROOT)
                    when {
                        mime.startsWith("image/") -> "photo"
                        mime.startsWith("video/") -> "video"
                        mime.startsWith("audio/") -> "voice"
                        else -> "document"
                    }
                } else "text"
            }
        }
    }

    private fun parseTimestampMs(m: JSONObject): Long {
        m.optLong("date_ms").takeIf { it > 0L }?.let { return it }
        m.optLong("created_at_ms").takeIf { it > 0L }?.let { return it }
        m.optLong("timestamp_ms").takeIf { it > 0L }?.let { return it }
        m.optLong("timestamp").takeIf { it > 0L }?.let { return if (it < 10_000_000_000L) it * 1000L else it }
        val dateStr = m.optNonNullString("date").trim()
        if (dateStr.isNotEmpty()) {
            dateStr.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000L else it }
            runCatching { Instant.parse(dateStr).toEpochMilli() }.getOrNull()?.let { return it }
        }
        return System.currentTimeMillis()
    }

    private fun parseReactionsArray(arr: JSONArray): List<ChatReaction> = buildList {
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val emoji = r.optNonNullString("emoji").ifBlank { r.optNonNullString("reaction") }
            if (emoji.isBlank()) continue
            val count = r.optInt("count", 1)
            val chosen = r.optBoolean("is_chosen_by_me", r.optBoolean("chosen_by_me", r.optBoolean("chosenByMe", false)))
            if (count > 0) add(ChatReaction(emoji, count, chosen))
        }
    }

    internal fun parseInlineKeyboard(arr: JSONArray?): List<InlineKeyboardRow>? {
        if (arr == null) return null
        return buildList {
            for (r in 0 until arr.length()) {
                val rowArr = arr.optJSONArray(r) ?: continue
                val buttons = buildList {
                    for (c in 0 until rowArr.length()) {
                        val b = rowArr.optJSONObject(c) ?: continue
                        val text = b.optNonNullString("text")
                        if (text.isBlank()) continue
                        val url = b.optNullableString("url")
                        val cb = b.optNullableString("callback_data")
                        val webApp = b.optNullableString("web_app_url")
                            ?: b.optJSONObject("web_app")?.optNullableString("url")
                        val (kind, payload) = when {
                            webApp != null -> InlineKeyboardButtonKind.MINI_APP to webApp
                            url != null -> InlineKeyboardButtonKind.URL to url
                            else -> InlineKeyboardButtonKind.CALLBACK to (cb ?: "")
                        }
                        add(
                            InlineKeyboardButtonModel(
                                id = "kb-$r-$c",
                                text = text,
                                kind = kind,
                                payload = payload,
                            ),
                        )
                    }
                }
                if (buttons.isNotEmpty()) add(InlineKeyboardRow(buttons))
            }
        }
    }

    private fun parsePollObject(pollObj: JSONObject?): TelegramPollModel? {
        if (pollObj == null) return null
        val question = pollObj.optNonNullString("question")
        val optArr = pollObj.optJSONArray("options") ?: return null
        if (question.isBlank() || optArr.length() == 0) return null
        val correctIdx = if (pollObj.has("correct_option_id") && !pollObj.isNull("correct_option_id")) pollObj.optInt("correct_option_id", -1) else -1
        val options = buildList {
            for (i in 0 until optArr.length()) {
                val o = optArr.optJSONObject(i)
                if (o != null) {
                    val oid = o.optNonNullString("id").ifBlank { "opt-${i + 1}" }
                    add(
                        TelegramPollOption(
                            id = oid,
                            text = o.optNonNullString("text"),
                            voterCount = o.optInt("voter_count", o.optInt("votes", 0)),
                            chosen = o.optBoolean("chosen", o.optBoolean("is_chosen", false)),
                            isCorrect = i == correctIdx,
                        ),
                    )
                } else {
                    val label = optArr.optNonNullString(i)
                    if (label.isNotBlank()) add(TelegramPollOption("opt-${i + 1}", label, 0, false, i == correctIdx))
                }
            }
        }
        return TelegramPollModel(
            question = question,
            options = options,
            isAnonymous = pollObj.optBoolean("is_anonymous", true),
            multipleAnswers = pollObj.optBoolean("multiple_choice", pollObj.optBoolean("multiple_answers", false)),
            isQuiz = pollObj.optBoolean("is_quiz", false),
            correctOptionId = if (correctIdx in options.indices) options[correctIdx].id else null,
            explanation = pollObj.optNonNullString("solution").ifBlank { pollObj.optNonNullString("explanation").ifBlank { null } },
            closed = pollObj.optBoolean("closed", pollObj.optBoolean("is_closed", false)),
        )
    }

    private fun parsePinnedMessageIds(resp: JSONObject): List<String> {
        val arr = resp.optJSONArray("pinned_message_ids") ?: resp.optJSONArray("pinned_ids")
        if (arr != null) {
            return buildList {
                for (i in 0 until arr.length()) {
                    arr.optLong(i).takeIf { it > 0L }?.toString()?.let(::add)
                }
            }
        }
        val pinsArr = resp.optJSONArray("pins") ?: return emptyList()
        return buildList {
            for (i in 0 until pinsArr.length()) {
                val p = pinsArr.optJSONObject(i) ?: continue
                p.optLong("message_id").takeIf { it > 0L }?.toString()?.let(::add)
            }
        }
    }

    internal fun parseServerFolders(resp: JSONObject): List<TelegramFolderTab> {
        val arr = resp.optJSONArray("folders") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(::parseServerFolderObject)?.let(::add)
            }
        }
    }

    internal fun parseServerFolderObject(f: JSONObject): TelegramFolderTab? {
        val id = f.optLong("id").takeIf { it > 0L }?.toString()
            ?: f.optNullableString("id")
            ?: return null
        if (id.lowercase() in RESERVED_FOLDER_TAB_IDS) return null
        val title = f.optNullableString("title") ?: return null
        val included = buildList {
            val arr = f.optJSONArray("included_chat_ids") ?: f.optJSONArray("includedChatIds")
            if (arr != null) for (i in 0 until arr.length()) add(arr.optLong(i).toString())
        }
        return TelegramFolderTab(
            id = id,
            title = title,
            icon = f.optNullableString("icon"),
            isBuiltIn = false,
            conversationIds = included,
            includeContacts = f.optBoolean("include_contacts", f.optBoolean("includeContacts", false)),
            includeBots = f.optBoolean("include_bots", f.optBoolean("includeBots", false)),
            includeGroups = f.optBoolean("include_groups", f.optBoolean("includeGroups", false)),
            includeChannels = f.optBoolean("include_channels", f.optBoolean("includeChannels", false)),
            excludeMuted = f.optBoolean("exclude_muted", f.optBoolean("excludeMuted", false)),
            excludeRead = f.optBoolean("exclude_read", f.optBoolean("excludeRead", false)),
            excludeArchived = f.optBoolean("exclude_archived", f.optBoolean("excludeArchived", true)),
        )
    }

    private fun parseServerContacts(resp: JSONObject): List<ServerContactItem> {
        val arr = resp.optJSONArray("contacts") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val uid = c.optLong("user_id").takeIf { it > 0L } ?: c.optLong("id", 0L)
                val username = c.optNonNullString("username")
                val displayName = c.optNonNullString("display_name")
                    .ifBlank { c.optNonNullString("first_name") }
                    .ifBlank { username }
                add(
                    ServerContactItem(
                        userId = uid,
                        username = username,
                        displayName = displayName,
                        phone = c.optNonNullString("phone", ""),
                        bio = c.optNonNullString("bio", ""),
                        chatId = c.optLong("chat_id").takeIf { it > 0L },
                    ),
                )
            }
        }
    }

    private fun parseServerSessions(resp: JSONObject): List<ServerSessionItem> {
        val arr = resp.optJSONArray("sessions") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val sid = s.optNonNullString("session_id").ifBlank { s.optNonNullString("id") }
                if (sid.isBlank()) continue
                add(
                    ServerSessionItem(
                        sessionId = sid,
                        deviceName = s.optNonNullString("device_name", "Unknown Device"),
                        platform = s.optNonNullString("platform", ""),
                        ipAddress = s.optNonNullString("ip", s.optNonNullString("ip_address", "")),
                        isCurrent = s.optBoolean("is_current", false),
                        lastActiveMs = s.optLong("last_active_ms", s.optLong("updated_at_ms", 0L)),
                    ),
                )
            }
        }
    }

    private fun mergeServerBots(myBotsResp: JSONObject?, fabushiBotsResp: JSONObject?): List<FabushiBotItem> {
        val map = LinkedHashMap<Long, FabushiBotItem>()
        myBotsResp?.optJSONArray("bots")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { parseFabushiBotDto(it, isFabushi = false) }?.let { map[it.botUserId] = it }
            }
        }
        fabushiBotsResp?.optJSONArray("bots")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { parseFabushiBotDto(it, isFabushi = true) }?.let { map[it.botUserId] = it }
            }
        }
        return map.values.toList()
    }

    internal fun parseFabushiBotDto(b: JSONObject, isFabushi: Boolean): FabushiBotItem? {
        val botUserId = b.optLong("bot_user_id").takeIf { it > 0L }
            ?: b.optLong("user_id").takeIf { it > 0L }
            ?: b.optLong("id").takeIf { it > 0L }
            ?: return null
        val username = b.optNonNullString("username", "").trimStart('@')
        val displayName = b.optNonNullString("display_name")
            .ifBlank { b.optNonNullString("title") }
            .ifBlank { username.ifBlank { "Bot #$botUserId" } }
        val codingObj = b.optJSONObject("coding_agent")
        val codingItem = codingObj?.let { ca ->
            val provWire = ca.optNonNullString("provider_kind", "claude_code")
            val permWire = ca.optNonNullString("permission_mode", "ask")
            CodingAgentBotItem(
                botId = botUserId.toString(),
                displayName = displayName,
                username = username,
                provider = CodingProviderKindUi.entries.firstOrNull { it.wire == provWire } ?: CodingProviderKindUi.CLAUDE_CODE,
                permissionMode = CodingPermissionModeUi.entries.firstOrNull { it.wire == permWire } ?: CodingPermissionModeUi.ASK,
                workspacePath = ca.optNonNullString("workspace_path", ""),
                useWorktree = ca.optBoolean("use_worktree", true),
                boundNodeId = b.optNonNullString("bound_node_id").ifBlank { ca.optNonNullString("bound_node_id").ifBlank { null } },
                activeBranch = ca.optNonNullString("active_branch", "main"),
                totalTurns = ca.optInt("total_turns", 0),
            )
        }
        val agentId = b.optNonNullString("agent_id", "")
        val serverExpr = b.optNullableString("avatar_expression")
            ?: b.optNullableString("avatarExpression")
        val resolvedExpr = serverExpr ?: loadPersistedBotAvatarExpression(
            botUserId.takeIf { it > 0L }?.toString(),
            agentId,
            username,
        )
        return FabushiBotItem(
            botUserId = botUserId,
            agentId = agentId,
            username = username,
            displayName = displayName,
            description = b.optNonNullString("description", ""),
            title = b.optNonNullString("title", displayName),
            executionState = b.optNonNullString("execution_state", ""),
            avatarShape = b.optNonNullString("avatar_shape", "circle"),
            avatarColor = b.optNonNullString("avatar_color", "#007AFF"),
            preferredModel = b.optNonNullString("preferred_model", ""),
            thinkingLevel = b.optNonNullString("thinking_level", ""),
            approvalMode = b.optNonNullString("approval_mode", "ask"),
            toolsetPreset = b.optNonNullString("toolset_preset", ""),
            companionChatId = b.optLong("companion_chat_id").takeIf { it > 0L },
            boundNodeId = b.optNonNullString("bound_node_id").ifBlank { codingItem?.boundNodeId },
            memoryEntriesCount = b.optInt("memory_entries_count", 0),
            skillsCount = b.optInt("skills_count", 0),
            isFabushiBot = isFabushi,
            codingAgent = codingItem,
            avatarExpression = resolvedExpr,
        )
    }

    private fun parseServerComputers(resp: JSONObject): List<ComputerNodeItem> {
        val arr = resp.optJSONArray("computers") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let(::parseServerComputerObject)?.let(::add)
            }
        }
    }

    internal fun parseServerComputerObject(c: JSONObject): ComputerNodeItem? {
        val nodeId = c.optNonNullString("node_id").ifBlank { c.optNonNullString("id") }.ifBlank { return null }
        val kindRaw = c.optNonNullString("kind", "").lowercase()
        val kind = when {
            kindRaw.contains("sandbox") -> ComputerNodeKind.CLOUD_SANDBOX
            kindRaw.contains("local") -> ComputerNodeKind.LOCAL_DEVICE
            else -> ComputerNodeKind.CLOUD_SERVER
        }
        val boundBots = buildList {
            val arr = c.optJSONArray("bound_bot_ids")
            if (arr != null) for (i in 0 until arr.length()) arr.optLong(i).takeIf { it > 0L }?.let(::add)
        }
        val resolution = c.optNonNullString("resolution", "")
        return ComputerNodeItem(
            id = nodeId,
            name = c.optNonNullString("display_name").ifBlank { nodeId },
            kind = kind,
            osInfo = c.optNonNullString("os_name", ""),
            online = c.optBoolean("online", false),
            cpuLoadPercent = 0,
            memorySummary = resolution,
            leaseOwner = null,
            humanTakeoverActive = false,
            host = c.optNonNullString("host").ifBlank { c.optNonNullString("ip_address").ifBlank { null } },
            sshPort = c.optInt("ssh_port", 0).takeIf { it > 0 },
            sshUsername = c.optNonNullString("ssh_username").ifBlank { null },
            authMethod = c.optNonNullString("auth_method").ifBlank { null },
            hasSavedCredential = c.optBoolean("has_saved_credential", false),
            resolution = resolution,
            runPolicy = c.optNonNullString("run_policy", "ask_every_time"),
            isCurrentDevice = c.optBoolean("is_current_device", false),
            deviceId = c.optNonNullString("device_id").ifBlank { null },
            tierBadge = c.optNonNullString("tier_badge", ""),
            boundBotIds = boundBots,
            latestFrameDataUrl = c.optNonNullString("latest_frame_data_url").ifBlank { null },
        )
    }

    private fun mergeComputerNodes(
        localNodesResp: JSONObject?,
        serverNodes: List<ComputerNodeItem>?,
        localMikaOnline: Boolean,
    ): List<ComputerNodeItem> {
        val map = LinkedHashMap<String, ComputerNodeItem>()
        // Contract #16: read `platform` & nested `viewport.{width,height}` from computer.listNodes
        localNodesResp?.optJSONArray("nodes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val n = arr.optJSONObject(i) ?: continue
                val id = n.optNonNullString("nodeId").ifBlank { continue }
                val vp = n.optJSONObject("viewport")
                val res = if (vp != null) "${vp.optInt("width", 0)}x${vp.optInt("height", 0)}" else ""
                val kind = when (n.optNonNullString("kind")) {
                    "cloud_server" -> ComputerNodeKind.CLOUD_SERVER
                    "cloud_sandbox" -> ComputerNodeKind.CLOUD_SANDBOX
                    else -> ComputerNodeKind.LOCAL_DEVICE
                }
                val isOnline = if (id == "local-android-mika") localMikaOnline else n.optNonNullString("status") == "online"
                map[id] = ComputerNodeItem(
                    id = id,
                    name = n.optNonNullString("name", id),
                    kind = kind,
                    osInfo = n.optNonNullString("platform", "android"),
                    online = isOnline,
                    cpuLoadPercent = 0,
                    memorySummary = res,
                    leaseOwner = n.optNonNullString("leaseHolder").ifBlank { null },
                    leaseGeneration = n.optLong("leaseGeneration", 0L),
                    resolution = res,
                    isCurrentDevice = id == "local-android-mika",
                )
            }
        }
        serverNodes?.forEach { srv ->
            map[srv.id] = srv
        }
        return map.values.toList()
    }

    private fun parseRemoteSessions(resp: JSONObject): List<RemoteSessionItem> {
        val arr = resp.optJSONArray("sessions") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val sid = s.optNonNullString("session_id").ifBlank { s.optNonNullString("id") }
                if (sid.isBlank()) continue
                add(
                    RemoteSessionItem(
                        sessionId = sid,
                        targetNodeId = s.optNonNullString("target_node_id", ""),
                        controllerKind = s.optNonNullString("controller_kind", ""),
                        controllerName = s.optNonNullString("controller_name", ""),
                        relayMode = s.optNonNullString("relay_mode", s.optNonNullString("mode", "")),
                        rttMs = if (s.has("rtt_ms") && !s.isNull("rtt_ms")) s.optInt("rtt_ms") else null,
                        fps = if (s.has("fps") && !s.isNull("fps")) s.optInt("fps") else null,
                        activeTool = s.optNonNullString("active_tool").ifBlank { null },
                    ),
                )
            }
        }
    }

    internal fun parseMcpGrants(resp: JSONObject): List<RemoteMcpGrantItem> {
        val arr = resp.optJSONArray("grants") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val g = arr.optJSONObject(i) ?: continue
                val scopes = buildList {
                    val sArr = g.optJSONArray("scopes")
                    if (sArr != null) for (j in 0 until sArr.length()) {
                        sArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                val nodes = buildList {
                    val nArr = g.optJSONArray("allowed_node_ids") ?: g.optJSONArray("allowedNodeIds")
                    if (nArr != null) for (j in 0 until nArr.length()) {
                        nArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                val connectors = buildList {
                    val cArr = g.optJSONArray("allowed_connector_ids") ?: g.optJSONArray("allowedConnectorIds")
                    if (cArr != null) for (j in 0 until cArr.length()) {
                        cArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(
                    RemoteMcpGrantItem(
                        familyId = g.optNonNullString("family_id").ifBlank { g.optNonNullString("familyId") },
                        clientName = g.optNonNullString("client_name").ifBlank { g.optNonNullString("clientName") },
                        scopes = scopes,
                        allowedNodeIds = nodes,
                        allowedConnectorIds = connectors,
                        createdAtMs = g.optLong("created_at_ms", g.optLong("createdAtMs", 0L)).coerceAtLeast(0L),
                        lastUsedMs = g.optLong("last_used_ms", g.optLong("lastUsedMs", 0L)).coerceAtLeast(0L),
                        expiresAtMs = g.optLong("expires_at_ms", g.optLong("expiresAtMs", 0L)).coerceAtLeast(0L),
                    ),
                )
            }
        }
    }

    private fun applyMagpieProvidersResponse(current: MagpieGatewayUiState, resp: JSONObject): MagpieGatewayUiState {
        val liveReady = resp.optBoolean("liveReady", false)
        val arr = resp.optJSONArray("providers")
        val byPreset = HashMap<String, JSONObject>()
        var totalReqs = 0L
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val pid = p.optNonNullString("presetId").ifBlank { p.optNonNullString("id") }
                if (pid.isNotBlank()) byPreset[pid] = p
                totalReqs += p.optLong("totalRequests", 0L)
            }
        }
        val updatedPresets = current.presets.map { preset ->
            val p = byPreset[preset.id]
            if (p != null) {
                val configured = p.optBoolean("configuredForLive", false) || p.optBoolean("hasApiKey", false)
                val failures = p.optInt("consecutiveFailures", 0)
                val enabled = p.optBoolean("enabled", true)
                preset.copy(
                    configured = configured,
                    healthy = configured && enabled && failures == 0,
                )
            } else {
                preset.copy(configured = false, healthy = false)
            }
        }
        val stratWire = resp.optNonNullString("routingStrategy")
        val strat = MagpieRoutingStrategy.entries.firstOrNull { it.wire.equals(stratWire, ignoreCase = true) } ?: current.strategy
        return current.copy(
            strategy = strat,
            liveReady = liveReady,
            presets = updatedPresets,
            totalRequests = totalReqs,
        )
    }

    private fun parseDharmaCountries(resp: JSONObject?): List<CountryOfferingNode> {
        val arr = resp?.optJSONArray("countries") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val code = c.optNonNullString("code").ifBlank { continue }
                val nameZh = c.optNonNullString("name_zh").ifBlank { c.optNonNullString("name_en", code) }
                val nameEn = c.optNonNullString("name_en", code)
                val lat = c.optDouble("lat", 0.0)
                val lon = if (c.has("lon")) c.optDouble("lon", 0.0) else c.optDouble("lng", 0.0)
                add(
                    CountryOfferingNode(
                        code = code,
                        nameZh = nameZh,
                        nameEn = nameEn,
                        region = c.optNonNullString("region", c.optNonNullString("continent", "")),
                        latitude = lat,
                        longitude = lon,
                        offeringsCount = c.optLong("offerings_count", 0L),
                        lampLitByMe = c.optBoolean("lamp_lit_by_me", false),
                    ),
                )
            }
        }
    }

    private fun parseWalletCollectibles(resp: JSONObject?): List<TonCollectibleItem> {
        val arr = resp?.optJSONArray("collectibles") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val meta = item.optJSONObject("metadata")
                val id = item.optNonNullString("itemId").ifBlank { item.optNonNullString("id") }
                val name = item.optNonNullString("title").ifBlank { item.optNonNullString("name") }
                val collection = item.optNonNullString("collectionName").ifBlank { item.optNonNullString("collection") }
                val kind = item.optNonNullString("kind").lowercase()
                val rarity = item.optNonNullString("rarity")
                val starsValue = item.optLong("starsValue", 0L)
                val floorTon = when {
                    item.has("floorTon") && !item.isNull("floorTon") -> item.optDouble("floorTon", 0.0)
                    meta != null && meta.has("floorTon") -> meta.optDouble("floorTon", 0.0)
                    starsValue > 0L -> starsValue.toDouble() / 100.0
                    else -> 0.0
                }
                val isGift = item.optBoolean("isGift", kind == "gift" || kind.contains("gift"))
                val badgeEmoji = item.optNonNullString("badgeEmoji")
                    .ifBlank { meta?.optNonNullString("badgeEmoji").orEmpty() }
                    .ifBlank {
                        when {
                            isGift -> "🎁"
                            rarity.equals("legendary", ignoreCase = true) -> "👑"
                            else -> "💎"
                        }
                    }
                add(
                    TonCollectibleItem(
                        id = id,
                        name = name,
                        collection = collection,
                        floorTon = floorTon,
                        badgeEmoji = badgeEmoji,
                        isGift = isGift,
                    ),
                )
            }
        }
    }

    internal fun parseHermesStudioState(
        current: HermesStudioUiState,
        sessionsResp: JSONObject?,
        memoryResp: JSONObject?,
        skillsResp: JSONObject?,
        cronResp: JSONObject?,
        kanbanResp: JSONObject?,
        approvalsResp: JSONObject?,
    ): HermesStudioUiState {
        val sessions = sessionsResp?.optJSONArray("sessions")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    add(
                        HermesSessionItem(
                            id = s.optNonNullString("sessionId").ifBlank { s.optNonNullString("id") },
                            title = s.optNonNullString("title"),
                            provider = s.optNonNullString("providerId").ifBlank { s.optNonNullString("provider") },
                            model = s.optNonNullString("model"),
                            parentBranchId = s.optNonNullString("parentSessionId")
                                .ifBlank { s.optNonNullString("parentBranchId") }
                                .ifBlank { null },
                            turnCount = if (s.has("messageCount")) s.optInt("messageCount", 0) else s.optInt("turnCount", 0),
                            lastOutput = s.optNonNullString("lastOutput", ""),
                        ),
                    )
                }
            }
        } ?: current.sessions

        var soul = current.soulMarkdown
        val memBlocks = mutableListOf<Pair<String, String>>()
        memoryResp?.optJSONArray("entries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val target = e.optNonNullString("target")
                val content = e.optNonNullString("content")
                if (target == "SOUL.md") soul = content
                else if (target.isNotBlank() && content.isNotBlank()) memBlocks += target to content
            }
        }

        val skills = skillsResp?.optJSONArray("skills")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val name = s.optNonNullString("name")
                    val id = s.optNonNullString("id").ifBlank { name }
                    add(
                        HermesSkillItem(
                            id = id,
                            name = name.ifBlank { id },
                            category = s.optNonNullString("category").ifBlank { "skill" },
                            description = s.optNonNullString("description"),
                            enabled = s.optBoolean("enabled", true),
                        ),
                    )
                }
            }
        } ?: current.skills

        val crons = cronResp?.optJSONArray("jobs")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val j = arr.optJSONObject(i) ?: continue
                    val prompt = j.optNonNullString("prompt")
                    val lastRunMs = if (j.has("lastRunMs") && !j.isNull("lastRunMs")) j.optLong("lastRunMs", 0L) else 0L
                    val lastStatus = j.optNonNullString("lastRunStatus").ifBlank {
                        if (lastRunMs > 0L) nowTimeLabel(lastRunMs) else ""
                    }
                    add(
                        HermesCronItem(
                            id = j.optNonNullString("jobId").ifBlank { j.optNonNullString("id") },
                            title = j.optNonNullString("title").ifBlank { prompt.take(40) },
                            scheduleExpr = j.optNonNullString("schedule").ifBlank { j.optNonNullString("scheduleExpr") },
                            prompt = prompt,
                            enabled = j.optBoolean("enabled", true),
                            lastRunStatus = lastStatus,
                        ),
                    )
                }
            }
        } ?: current.cronJobs

        val kanban = kanbanResp?.optJSONArray("cards")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val colRaw = c.optNonNullString("columnId").ifBlank { c.optNonNullString("column") }
                    val col = parseKanbanColumn(colRaw)
                    add(
                        HermesKanbanCard(
                            id = c.optNonNullString("cardId").ifBlank { c.optNonNullString("id") },
                            title = c.optNonNullString("title"),
                            assigneeAgent = c.optNonNullString("assignee").ifBlank { c.optNonNullString("assigneeAgent") },
                            column = col,
                        ),
                    )
                }
            }
        } ?: current.kanbanCards

        val approvals = approvalsResp?.optJSONArray("approvals")?.let { arr ->
            buildList {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val riskRaw = a.optNonNullString("riskLevel").ifBlank { a.optNonNullString("riskTier") }
                    val tier = parseActionRiskTier(riskRaw)
                    add(
                        HermesApprovalRequest(
                            id = a.optNonNullString("approvalId").ifBlank { a.optNonNullString("id") },
                            toolName = a.optNonNullString("toolName"),
                            summary = a.optNonNullString("commandSummary").ifBlank { a.optNonNullString("summary") },
                            riskTier = tier,
                            status = a.optNonNullString("status", "pending"),
                        ),
                    )
                }
            }
        } ?: current.approvals

        return current.copy(
            sessions = sessions,
            activeSessionId = current.activeSessionId.takeIf { id -> id.isNotBlank() && sessions.any { it.id == id } }
                ?: sessions.firstOrNull()?.id.orEmpty(),
            soulMarkdown = soul,
            memoryBlocks = if (memoryResp != null) memBlocks else current.memoryBlocks,
            skills = skills,
            cronJobs = crons,
            kanbanCards = kanban,
            approvals = approvals,
        )
    }

    private fun KanbanColumn.toRustColumnId(): String = when (this) {
        KanbanColumn.BACKLOG -> "todo"
        KanbanColumn.IN_PROGRESS -> "in_progress"
        KanbanColumn.REVIEW -> "review"
        KanbanColumn.DONE -> "done"
    }

    private fun parseKanbanColumn(raw: String): KanbanColumn = when (raw.trim().lowercase()) {
        "todo", "backlog" -> KanbanColumn.BACKLOG
        "in_progress", "inprogress" -> KanbanColumn.IN_PROGRESS
        "review" -> KanbanColumn.REVIEW
        "done", "completed" -> KanbanColumn.DONE
        else -> KanbanColumn.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: KanbanColumn.BACKLOG
    }

    private fun parseActionRiskTier(raw: String): ActionRiskTier = when (raw.trim().lowercase()) {
        "r0", "read", "readonly", "none" -> ActionRiskTier.R0_READ
        "r1", "low" -> ActionRiskTier.R1_LOW
        "r2", "medium", "moderate" -> ActionRiskTier.R2_MEDIUM
        "r3", "high" -> ActionRiskTier.R3_HIGH
        "r4", "critical", "critical_irreversible", "destructive" -> ActionRiskTier.R4_CRITICAL
        else -> ActionRiskTier.entries.firstOrNull {
            it.code.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
        } ?: ActionRiskTier.R3_HIGH
    }

    internal fun parseMikaConfirmPayload(raw: String, fallbackThreadId: String): Pair<String, String?> {
        val sep = raw.indexOf(':')
        if (sep < 0) {
            val decodedThread = decodeConfirmSegment(raw).ifBlank { fallbackThreadId }
            return decodedThread to null
        }
        val encThread = raw.substring(0, sep)
        val encAsk = raw.substring(sep + 1)
        val decodedThread = decodeConfirmSegment(encThread).ifBlank { fallbackThreadId }
        val decodedAsk = decodeConfirmSegment(encAsk).ifBlank { null }
        return decodedThread to decodedAsk
    }

    private fun decodeConfirmSegment(encoded: String): String =
        runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault(encoded)

    private fun refreshInChatSearchForMessages(
        cur: TelegramUiState,
        chatId: String,
        messages: List<TelegramMessageItem>,
    ): InChatSearchState {
        if (cur.activeChatId != chatId || !cur.inChatSearchState.active || cur.inChatSearchState.query.isBlank()) {
            return cur.inChatSearchState
        }
        val mIds = agentResilienceController.computeInChatMatches(messages, cur.inChatSearchState.query)
        val prevActiveId = cur.inChatSearchState.activeMatchMessageId
        val preservedIdx = prevActiveId?.let { id -> mIds.indexOf(id).takeIf { it >= 0 } }
        val nextIdx = preservedIdx ?: cur.inChatSearchState.activeMatchIndex.coerceIn(0, (mIds.size - 1).coerceAtLeast(0))
        return cur.inChatSearchState.copy(
            matchedMessageIds = mIds,
            activeMatchIndex = nextIdx,
        )
    }

    private fun appendMessageToChat(conversationId: String, message: TelegramMessageItem, clearDraft: Boolean) {
        if (clearDraft) {
            chatDraftEpochFor(conversationId).incrementAndGet()
            agentResilienceController.persistLocalDraft(_state.value.activeAccountId, conversationId, "")
        }
        _state.update { current ->
            val existing = current.messagesByChat[conversationId].orEmpty()
            val match = existing.firstOrNull {
                it.id == message.id || (message.clientNonce != null && it.clientNonce == message.clientNonce)
            }
            val resolvedMessage = if (match?.deliveryState == "read") {
                message.copy(deliveryState = "read")
            } else message
            val list = existing.filterNot {
                it.id == resolvedMessage.id || (resolvedMessage.clientNonce != null && it.clientNonce == resolvedMessage.clientNonce)
            } + resolvedMessage
            val updatedChats = current.chats.map { chat ->
                if (chat.id == conversationId) {
                    chat.copy(
                        preview = resolvedMessage.text.lineSequence().firstOrNull().orEmpty().take(72),
                        time = resolvedMessage.time,
                        lastMessageAtMs = maxOf(chat.lastMessageAtMs, resolvedMessage.timestampMs),
                        lastMessageOutgoing = resolvedMessage.outgoing,
                        lastDeliveryState = if (chat.lastDeliveryState == "read" && match?.id == resolvedMessage.id) "read" else resolvedMessage.deliveryState,
                        draftText = if (clearDraft) "" else chat.draftText,
                    )
                } else chat
            }
            current.copy(
                messagesByChat = current.messagesByChat + (conversationId to list),
                chats = sortTelegramChats(updatedChats),
                replyTarget = if (clearDraft) null else current.replyTarget,
                inChatSearchState = refreshInChatSearchForMessages(current, conversationId, list),
            )
        }
    }

    private fun updateMessageInChat(
        conversationId: String,
        messageId: String,
        transform: (TelegramMessageItem) -> TelegramMessageItem,
    ) {
        _state.update { current ->
            val updated = current.messagesByChat[conversationId].orEmpty().map {
                if (it.id == messageId) transform(it) else it
            }
            current.copy(
                messagesByChat = current.messagesByChat + (conversationId to updated),
                inChatSearchState = refreshInChatSearchForMessages(current, conversationId, updated),
            )
        }
    }

    private fun sendProtocolV2Command(command: JSONObject): Result<JSONObject> {
        val reqId = "tg-cmd-${UUID.randomUUID()}"
        val envelope = JSONObject()
            .put("protocolVersion", 2)
            .put(
                "context",
                JSONObject()
                    .put("requestId", reqId)
                    .put("deviceId", "android:native")
                    .put("actorId", actorId)
                    .put("sessionId", "account-session:android-native")
                    .put("sentAtMs", System.currentTimeMillis()),
            )
            .put("command", command)
        return hostRequestResult("feature.messaging.execute", JSONObject().put("requestId", reqId).put("envelope", envelope))
    }

    internal fun serializeEntities(entities: List<MessageEntity>): JSONArray {
        val arr = JSONArray()
        entities.forEach { e ->
            val entityTypeObj = when (e.type) {
                MessageEntityType.BOLD -> JSONObject().put("type", "Bold")
                MessageEntityType.ITALIC -> JSONObject().put("type", "Italic")
                MessageEntityType.UNDERLINE -> JSONObject().put("type", "Underline")
                MessageEntityType.STRIKETHROUGH -> JSONObject().put("type", "Strikethrough")
                MessageEntityType.SPOILER -> JSONObject().put("type", "Spoiler")
                MessageEntityType.CODE -> JSONObject().put("type", "Code")
                MessageEntityType.PRE -> JSONObject()
                    .put("type", "Pre")
                    .put("value", JSONObject().put("language", e.language ?: JSONObject.NULL))
                MessageEntityType.URL -> JSONObject().put("type", "Url")
                MessageEntityType.TEXT_URL -> JSONObject()
                    .put("type", "TextUrl")
                    .put("value", JSONObject().put("url", e.url.orEmpty()))
                MessageEntityType.MENTION -> JSONObject().put("type", "Mention")
                MessageEntityType.HASHTAG -> JSONObject().put("type", "Hashtag")
                MessageEntityType.BOT_COMMAND -> JSONObject().put("type", "BotCommand")
            }
            arr.put(
                JSONObject()
                    .put("offset", e.offset)
                    .put("length", e.length)
                    .put("entity_type", entityTypeObj),
            )
        }
        return arr
    }

    private fun sortTelegramChats(chats: List<TelegramChatItem>): List<TelegramChatItem> =
        chats.sortedWith(
            compareBy<TelegramChatItem> { it.isArchived }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.lastMessageAtMs }
                .thenBy { it.id },
        )

    private fun nowTimeLabel(epochMs: Long = System.currentTimeMillis()): String =
        TelegramLocalTimeFormatter.formatLocalTime(epochMs)

    // ========================================================================
    // Desktop v2.1.18 + OpenBot Mobile: Workspace, Context, Queue & Trace APIs
    // ========================================================================

    fun setWorkspaceDrawerOpen(open: Boolean) {
        _state.update { it.copy(workspaceDrawerOpen = open) }
    }

    fun toggleSplitPaneRail() {
        _state.update { cur ->
            val next = !cur.splitPaneRailCollapsed
            prefs.edit().putBoolean("split_pane_rail_collapsed", next).apply()
            cur.copy(splitPaneRailCollapsed = next)
        }
    }

    fun setWhatsNewVisible(visible: Boolean) {
        _state.update { it.copy(whatsNewVisible = visible) }
        if (!visible) {
            prefs.edit().putString("whats_new_seen_version", FabushiWhatsNewCatalog.CURRENT_RELEASE_VERSION).apply()
        }
    }

    fun openInChatBrowser(
        url: String,
        title: String = "",
        takeoverMode: Boolean = false,
        takeoverChatId: String? = null,
        takeoverCardId: String? = null,
        takeoverInstruction: String = "",
        isOAuthFlow: Boolean = false,
    ) {
        val clean = url.trim()
        if (!isSafeInChatBrowserUrl(clean)) {
            postBanner(if (isEnglishLanguage(_state.value.uiLanguage)) "Blocked unsupported URL scheme" else "已拦截不安全的链接协议")
            return
        }
        val cur = _state.value
        var resolvedTakeover = takeoverMode
        var resolvedChatId = takeoverChatId
        var resolvedCardId = takeoverCardId
        var resolvedInstruction = takeoverInstruction
        if (!resolvedTakeover) {
            val activeCidStr = cur.activeChatId
            val activeNumeric = activeCidStr?.toLongOrNull()
            val matchingCard = activeNumeric?.let { cid ->
                cur.localCardsByChat[cid].orEmpty().lastOrNull { card ->
                    val normKind = card.cardKind.trim().lowercase(java.util.Locale.ROOT)
                    !card.terminal &&
                        normKind in setOf("browserlivepreview", "clickcaptcha", "qrlogin") &&
                        runCatching {
                            val obj = JSONObject(card.payloadJson)
                            val cardUrl = (obj.optNullableString("url")
                                ?: obj.optNullableString("previewUrl")
                                ?: obj.optNullableString("targetUrl")
                                ?: obj.optNullableString("reauthUrl"))?.trim()
                            cardUrl == clean || (cardUrl.isNullOrBlank() && normKind == "browserlivepreview")
                        }.getOrDefault(false)
                }
            }
            if (matchingCard != null) {
                resolvedTakeover = true
                resolvedChatId = activeCidStr
                resolvedCardId = matchingCard.cardId
                val obj = runCatching { JSONObject(matchingCard.payloadJson) }.getOrNull()
                if (resolvedInstruction.isBlank()) {
                    resolvedInstruction = obj?.optNullableString("instruction")
                        ?: obj?.optNullableString("summary")
                        ?: obj?.optNullableString("reason")
                        ?: ""
                }
            }
        }
        val detectedOAuth = isOAuthFlow || isOAuthBrowserUrl(clean)
        _state.update {
            it.copy(
                inChatBrowser = InChatBrowserState(
                    visible = true,
                    url = clean,
                    title = title.ifBlank { clean },
                    isLoading = true,
                    takeoverMode = resolvedTakeover,
                    takeoverChatId = resolvedChatId,
                    takeoverCardId = resolvedCardId,
                    takeoverInstruction = resolvedInstruction,
                    isOAuthFlow = detectedOAuth,
                ),
            )
        }
    }

    fun resumeBrowserTakeover(chatId: String? = null, cardId: String? = null) {
        val explicitChatId = chatId?.trim()?.takeIf { it.isNotEmpty() }
        val explicitCardId = cardId?.trim()?.takeIf { it.isNotEmpty() }
        val snapBrowser = _state.value.inChatBrowser
        if (!snapBrowser.takeoverMode && explicitChatId == null && explicitCardId == null) {
            return
        }

        var shouldDispatchResume = false
        var resolvedChatId: String? = null
        var resolvedCardId: String? = null
        var numericCid: Long? = null

        _state.update { cur ->
            shouldDispatchResume = false
            val b = cur.inChatBrowser
            if (!b.takeoverMode && explicitChatId == null && explicitCardId == null) {
                return@update cur
            }
            val cidStr = explicitChatId
                ?: b.takeoverChatId?.trim()?.takeIf { it.isNotEmpty() }
                ?: cur.activeChatId
            val cidNum = cidStr?.toLongOrNull()
            val targetCardId = explicitCardId
                ?: b.takeoverCardId?.trim()?.takeIf { it.isNotEmpty() }
                ?: cidNum?.let { cid ->
                    cur.localCardsByChat[cid].orEmpty()
                        .lastOrNull {
                            !it.terminal &&
                                it.cardKind.trim().lowercase(java.util.Locale.ROOT) in setOf("browserlivepreview", "clickcaptcha", "qrlogin")
                        }
                        ?.cardId
                }
            val targetCard = if (cidNum != null && !targetCardId.isNullOrBlank()) {
                cur.localCardsByChat[cidNum].orEmpty().firstOrNull { it.cardId == targetCardId }
            } else {
                null
            }
            if (targetCard?.terminal == true) {
                return@update cur.copy(inChatBrowser = InChatBrowserState())
            }
            shouldDispatchResume = true
            resolvedChatId = cidStr
            resolvedCardId = targetCardId
            numericCid = cidNum
            val nextCardsByChat = if (cidNum != null && !targetCardId.isNullOrBlank()) {
                val updated = cur.localCardsByChat[cidNum].orEmpty().map { c ->
                    if (c.cardId == targetCardId) c.copy(status = "completed", terminal = true) else c
                }
                cur.localCardsByChat + (cidNum to updated)
            } else {
                cur.localCardsByChat
            }
            cur.copy(
                inChatBrowser = InChatBrowserState(),
                localCardsByChat = nextCardsByChat,
            )
        }

        if (!shouldDispatchResume) return

        val finalNumericCid = numericCid
        val finalCardId = resolvedCardId
        if (finalNumericCid != null && !finalCardId.isNullOrBlank()) {
            updateLocalCardStatus(
                chatId = finalNumericCid,
                cardId = finalCardId,
                status = "completed",
            )
        }

        val finalChatId = resolvedChatId
        val matchingTask = finalChatId?.let { cid ->
            _state.value.backgroundTasks.firstOrNull { it.chatId == cid && it.status.isActive }
        }
        val isEn = isEnglishLanguage(_state.value.uiLanguage)
        if (matchingTask != null) {
            wakeBackgroundTask(matchingTask.id)
        } else if (!finalChatId.isNullOrBlank()) {
            val resumeMsg = if (isEn) {
                "I've completed the browser step — please continue."
            } else {
                "已完成浏览器接管操作，请继续执行。"
            }
            enqueueOrSendMessage(finalChatId, resumeMsg)
        }

        billingCommunityController.refreshOrcaInbox()
        postBanner(if (isEn) "Takeover completed — bot resumed" else "已完成接管并通知智能体继续执行")
    }

    fun updateInChatBrowserState(url: String? = null, title: String? = null, isLoading: Boolean? = null) {
        _state.update { cur ->
            val b = cur.inChatBrowser
            val nextUrl = url?.takeIf { isSafeInChatBrowserUrl(it) } ?: b.url
            cur.copy(
                inChatBrowser = b.copy(
                    url = nextUrl,
                    title = title?.ifBlank { b.title } ?: b.title,
                    isLoading = isLoading ?: b.isLoading,
                    isOAuthFlow = b.isOAuthFlow || isOAuthBrowserUrl(nextUrl),
                ),
            )
        }
    }

    fun closeInChatBrowser() {
        _state.update { it.copy(inChatBrowser = InChatBrowserState()) }
    }

    fun reportInChatBrowserNavigationFailed(errorMessage: String) {
        val clean = errorMessage.trim().ifBlank { "NavigationFailed" }
        _state.update { cur ->
            cur.copy(
                inChatBrowser = cur.inChatBrowser.copy(
                    isLoading = false,
                    navigationFailed = true,
                    errorMessage = clean,
                ),
                miniAppPip = cur.miniAppPip.copy(
                    navigationFailed = true,
                    errorMessage = clean,
                ),
            )
        }
    }

    fun reloadInChatBrowser() {
        _state.update { cur ->
            cur.copy(
                inChatBrowser = cur.inChatBrowser.copy(
                    isLoading = true,
                    navigationFailed = false,
                    errorMessage = null,
                    reloadNonce = cur.inChatBrowser.reloadNonce + 1,
                ),
                miniAppPip = cur.miniAppPip.copy(
                    navigationFailed = false,
                    errorMessage = null,
                    reloadNonce = cur.miniAppPip.reloadNonce + 1,
                ),
            )
        }
    }

    fun launchRemoteMiniApp(
        botUsername: String,
        shortName: String,
        chatId: String? = null,
        startParam: String? = null,
    ) {
        val cleanBot = botUsername.trim().trimStart('@').ifBlank { return }
        val cleanShort = shortName.trim().ifBlank { return }
        if (!_state.value.isAuthenticated) {
            postBanner("启动远端小程序需连接已登录服务器会话")
            return
        }
        val capturedGen = generationFence.currentGeneration
        // R6: Defer WebView navigation (`launchReady = false`) until `/launch` returns signed tgWebAppData
        _state.update { cur ->
            cur.copy(
                inChatBrowser = InChatBrowserState(
                    visible = true,
                    url = "",
                    title = cleanShort,
                    isLoading = true,
                    navigationFailed = false,
                    errorMessage = null,
                    launchReady = false,
                ),
            )
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val session = hostRequestResult("telegram.server.session").getOrNull()
                    val ep = session?.optNonNullString("endpoint")?.trim()?.trimEnd('/')
                        ?.takeIf { it.isNotBlank() }
                        ?: _state.value.serverEndpoint.trim().trimEnd('/')
                    val token = session?.optNonNullString("token")?.trim().orEmpty()
                    val host = mahayanaHost ?: error("MahayanaHost unavailable")
                    MiniAppPlatformBridge(host).launchTelegramMiniApp(
                        serverEndpoint = ep,
                        bearerToken = token,
                        botUsername = cleanBot,
                        shortName = cleanShort,
                        chatId = chatId?.toLongOrNull(),
                        startParam = startParam,
                    )
                }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { launch ->
                val finalUrl = buildDeferredMiniAppLaunchUrl(launch.launchUrl, launch.signedInitData)
                if (!isSafeInChatBrowserUrl(finalUrl)) {
                    reportInChatBrowserNavigationFailed("Invalid Mini App launch URL")
                    return@onSuccess
                }
                _state.update { cur ->
                    cur.copy(
                        inChatBrowser = cur.inChatBrowser.copy(
                            visible = true,
                            url = finalUrl,
                            title = cleanShort,
                            isLoading = true,
                            navigationFailed = false,
                            errorMessage = null,
                            initDataSigned = launch.signedInitData,
                            launchReady = true,
                        ),
                        miniAppPip = cur.miniAppPip.copy(
                            active = true,
                            botUsername = cleanBot,
                            shortName = cleanShort,
                            appTitle = cleanShort,
                            launchUrl = finalUrl,
                            signedInitData = launch.signedInitData,
                            navigationFailed = false,
                            errorMessage = null,
                        ),
                    )
                }
            }.onFailure { err ->
                reportInChatBrowserNavigationFailed(err.message ?: "Mini App /launch failed")
            }
        }
    }

    fun dismissCallbackAlert() {
        _state.update { it.copy(activeCallbackAlert = null) }
    }

    fun dismissMiniAppControlBanner() {
        _state.update { it.copy(miniAppControlBanner = null) }
    }

    // ------------------------------------------------------------------------
    // Live Server Marketplace (GET/POST/DELETE /api/v1/marketplace/*)
    // ------------------------------------------------------------------------

    fun updateMarketplaceSearch(query: String) {
        _state.update { it.copy(marketplace = it.marketplace.copy(searchQuery = query)) }
    }

    fun setMarketplaceFilterKind(kind: MarketplaceFilterKind) {
        _state.update { it.copy(marketplace = it.marketplace.copy(filterKind = kind, selectedCategory = null)) }
    }

    fun setMarketplaceCategory(category: String?) {
        _state.update { it.copy(marketplace = it.marketplace.copy(selectedCategory = category)) }
    }

    fun setMarketplaceInstalledOnly(installedOnly: Boolean) {
        _state.update { it.copy(marketplace = it.marketplace.copy(installedOnly = installedOnly)) }
    }

    fun refreshMarketplace(queryOverride: String? = null) {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = marketplaceEpoch.get()
        val q = (queryOverride ?: _state.value.marketplace.searchQuery).trim()
        _state.update { it.copy(marketplace = it.marketplace.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val (catalogRes, connRes) = withContext(Dispatchers.IO) {
                val catParams = JSONObject()
                if (q.isNotEmpty()) catParams.put("q", q)
                val cat = hostRequestResult("telegram.server.marketplaceCatalog", catParams)
                val conns = hostRequestResult("telegram.server.marketplaceConnections")
                cat to conns
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val firstErr = catalogRes.exceptionOrNull() ?: connRes.exceptionOrNull()
            if (isUnauthorizedError(firstErr)) {
                handleUnauthorizedSession(firstErr?.message ?: "HTTP 401", capturedGen)
                return@launch
            }
            val apps = catalogRes.getOrNull()?.let(::parseMarketplaceApps) ?: _state.value.marketplace.apps
            val agents = catalogRes.getOrNull()?.let(::parseMarketplaceAgents) ?: _state.value.marketplace.agents
            val skills = catalogRes.getOrNull()?.let(::parseMarketplaceSkills) ?: _state.value.marketplace.skills
            val connections = connRes.getOrNull()?.let(::parseMarketplaceConnections) ?: _state.value.marketplace.connections
            val errMsg = if (catalogRes.isFailure) catalogRes.exceptionOrNull()?.message else null
            _state.update { cur ->
                if (marketplaceEpoch.get() != capturedEpoch) {
                    cur.copy(marketplace = cur.marketplace.copy(loading = false))
                } else {
                    cur.copy(
                        marketplace = cur.marketplace.copy(
                            loading = false,
                            error = errMsg,
                            apps = apps,
                            agents = agents,
                            skills = skills,
                            connections = connections,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    fun connectMarketplaceApp(
        app: MarketplaceAppItem,
        credential: String = "",
        endpoint: String = "",
    ) {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号")
            return
        }
        val capturedGen = generationFence.currentGeneration
        marketplaceEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val payload = JSONObject()
                    .put("appId", app.appId)
                    .put("kind", app.kind)
                    .put("name", app.name)
                    .put("transport", app.transport)
                val cleanUrl = endpoint.trim().ifBlank { app.url.orEmpty() }
                if (cleanUrl.isNotBlank()) payload.put("endpoint", cleanUrl)
                if (credential.isNotBlank()) payload.put("credential", credential.trim())
                hostRequestResult("telegram.server.marketplaceConnect", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val connObj = resp.optJSONObject("connection") ?: resp
                val parsed = parseMarketplaceConnectionObj(connObj, fallbackAppId = app.appId, fallbackName = app.name)
                _state.update { cur ->
                    val merged = cur.marketplace.connections.filterNot { it.appId == parsed.appId } + parsed
                    cur.copy(
                        marketplace = cur.marketplace.copy(connections = merged),
                        toastBanner = if (isEnglishLanguage(cur.uiLanguage)) "Connected ${app.name}" else "已连接 ${app.name}",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("连接 ${app.name} 失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun disconnectMarketplaceApp(appId: String) {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        marketplaceEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.marketplaceDisconnect", JSONObject().put("appId", appId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        marketplace = cur.marketplace.copy(
                            connections = cur.marketplace.connections.filterNot { it.appId == appId },
                        ),
                        toastBanner = if (isEnglishLanguage(cur.uiLanguage)) "Disconnected" else "已断开连接",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("断开连接失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun probeMarketplaceApp(appId: String) {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.marketplaceProbe", JSONObject().put("appId", appId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val toolsArr = resp.optJSONArray("tools") ?: resp.optJSONArray("discoveredTools")
                val tools = parseMarketplaceTools(toolsArr)
                _state.update { cur ->
                    val updated = cur.marketplace.connections.map { c ->
                        if (c.appId == appId) c.copy(discoveredTools = tools, status = "connected", lastError = null) else c
                    }
                    cur.copy(
                        marketplace = cur.marketplace.copy(connections = updated),
                        toastBanner = if (isEnglishLanguage(cur.uiLanguage)) {
                            "Probe succeeded (${tools.size} tools)"
                        } else {
                            "探测成功（发现 ${tools.size} 个可用工具）"
                        },
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("探测连接失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun installMarketplaceAgent(agent: MarketplaceAgentItem, openChatAfter: Boolean = true) {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号")
            return
        }
        val capturedGen = generationFence.currentGeneration
        marketplaceEpoch.incrementAndGet()
        botsEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.marketplaceInstallAgent", JSONObject().put("slug", agent.slug))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val botObj = resp.optJSONObject("bot")
                val parsedBot = botObj?.let { parseFabushiBotObj(it) }
                _state.update { cur ->
                    val nextBots = if (parsedBot != null) {
                        cur.fabushiBots.filterNot { it.botUserId == parsedBot.botUserId } + parsedBot
                    } else cur.fabushiBots
                    cur.copy(
                        fabushiBots = nextBots,
                        toastBanner = if (isEnglishLanguage(cur.uiLanguage)) {
                            "Installed agent ${agent.name}"
                        } else {
                            "已安装智能体 ${agent.name}"
                        },
                    )
                }
                refreshServerBots()
                if (openChatAfter && parsedBot != null) {
                    openBotChat(parsedBot)
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("安装智能体失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun installMarketplaceSkill(skill: MarketplaceSkillItem, botId: Long? = null) {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号")
            return
        }
        val capturedGen = generationFence.currentGeneration
        marketplaceEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val payload = JSONObject().put("slug", skill.slug)
                if (botId != null && botId > 0L) payload.put("botId", botId)
                hostRequestResult("telegram.server.marketplaceInstallSkill", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        marketplace = cur.marketplace.copy(
                            installedSkillSlugs = cur.marketplace.installedSkillSlugs + skill.slug,
                        ),
                        toastBanner = if (isEnglishLanguage(cur.uiLanguage)) {
                            "Installed skill ${skill.name}"
                        } else {
                            "已安装技能 ${skill.name}"
                        },
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("安装技能失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    fun startMarketplaceOAuth(app: MarketplaceAppItem, openInBrowser: Boolean = true) {
        if (!_state.value.isAuthenticated) {
            postBanner("请先登录服务器账号")
            return
        }
        val capturedGen = generationFence.currentGeneration
        marketplaceOAuthPollJob?.cancel()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.marketplaceOAuthStart", JSONObject().put("connector", app.slug.ifBlank { app.appId }))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val attemptId = resp.optNonNullString("attempt_id").ifBlank { resp.optNonNullString("attemptId") }
                val authUrl = resp.optNonNullString("authorize_url").ifBlank { resp.optNonNullString("authorizeUrl") }
                if (attemptId.isBlank()) {
                    postBanner("OAuth 启动返回无效凭证")
                    return@onSuccess
                }
                _state.update { cur ->
                    cur.copy(
                        marketplace = cur.marketplace.copy(
                            oauthPending = MarketplaceOAuthPendingState(
                                connector = app.name,
                                attemptId = attemptId,
                                authorizeUrl = authUrl,
                                status = "pending",
                            ),
                        ),
                    )
                }
                if (openInBrowser && isSafeInChatBrowserUrl(authUrl)) {
                    openInChatBrowser(authUrl, app.name, isOAuthFlow = true)
                }
                pollMarketplaceOAuth(attemptId, capturedGen)
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    postBanner("启动 OAuth 授权失败：${err.message ?: "服务端未配置 OAuth"}")
                }
            }
        }
    }

    private fun pollMarketplaceOAuth(attemptId: String, capturedGen: Long) {
        marketplaceOAuthPollJob?.cancel()
        marketplaceOAuthPollJob = viewModelScope.launch {
            for (attempt in 0 until 45) {
                delay(2_000L)
                if (!generationFence.isCurrent(capturedGen) || !isActive) return@launch
                val res = withContext(Dispatchers.IO) {
                    hostRequestResult("telegram.server.marketplaceOAuthPoll", JSONObject().put("attemptId", attemptId))
                }
                val body = res.getOrNull() ?: continue
                val status = body.optNonNullString("status", "pending").lowercase()
                if (status == "completed" || status == "connected" || status == "authorized") {
                    _state.update { cur ->
                        cur.copy(
                            marketplace = cur.marketplace.copy(oauthPending = null),
                            inChatBrowser = InChatBrowserState(),
                            toastBanner = if (isEnglishLanguage(cur.uiLanguage)) "OAuth connection complete" else "OAuth 授权已完成",
                        )
                    }
                    refreshMarketplace()
                    return@launch
                } else if (status == "failed" || status == "expired" || status == "cancelled") {
                    _state.update { cur ->
                        cur.copy(
                            marketplace = cur.marketplace.copy(oauthPending = null),
                            toastBanner = "OAuth 授权未完成：$status",
                        )
                    }
                    return@launch
                }
            }
        }
    }

    fun cancelMarketplaceOAuth() {
        marketplaceOAuthPollJob?.cancel()
        marketplaceOAuthPollJob = null
        _state.update { cur -> cur.copy(marketplace = cur.marketplace.copy(oauthPending = null)) }
    }

    fun tryMarketplacePromptInChat(promptText: String) {
        val clean = promptText.trim()
        if (clean.isEmpty()) return
        val targetBotChat = _state.value.chats.firstOrNull { it.isBot && !it.isArchived }
            ?: _state.value.chats.firstOrNull { !it.isArchived }
        if (targetBotChat != null) {
            openChat(targetBotChat.id)
            updateDraft(targetBotChat.id, clean)
        } else {
            val bot = _state.value.fabushiBots.firstOrNull()
            if (bot != null) {
                openBotChat(bot)
                postBanner("已填充提示词：$clean")
            } else {
                postBanner("请先打开或创建一个智能体会话")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Live Usage & Credits Report (GET /api/v1/hermes/usage + /api/v1/wallet/*)
    // ------------------------------------------------------------------------

    fun setUsageRangeDays(days: Int) {
        val bounded = when (days) {
            14 -> 14
            30 -> 30
            else -> 7
        }
        _state.update { it.copy(usageCredits = it.usageCredits.copy(rangeDays = bounded)) }
        refreshUsageAndCredits(bounded)
    }

    fun refreshUsageAndCredits(daysOverride: Int? = null, botId: Long? = null) {
        if (!_state.value.isAuthenticated) return
        val days = daysOverride ?: _state.value.usageCredits.rangeDays
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = usageEpoch.get()
        _state.update { it.copy(usageCredits = it.usageCredits.copy(loading = true, error = null, rangeDays = days)) }
        viewModelScope.launch {
            val (usageRes, balRes, txRes) = withContext(Dispatchers.IO) {
                val uParams = JSONObject().put("days", days)
                if (botId != null && botId > 0L) uParams.put("botId", botId)
                val u = hostRequestResult("telegram.server.hermesUsage", uParams)
                val b = hostRequestResult("telegram.server.walletBalance")
                val t = hostRequestResult("telegram.server.walletTransactions", JSONObject().put("limit", 25))
                Triple(u, b, t)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val authErr = listOf(usageRes, balRes, txRes).firstNotNullOfOrNull { r ->
                r.exceptionOrNull()?.takeIf { isUnauthorizedError(it) }
            }
            if (authErr != null) {
                handleUnauthorizedSession(authErr.message ?: "HTTP 401", capturedGen)
                return@launch
            }
            val usageObj = usageRes.getOrNull()
            val balObj = balRes.getOrNull()
            val txObj = txRes.getOrNull()

            val totalsObj = usageObj?.optJSONObject("totals") ?: usageObj
            val totals = UsageTotals(
                processedTokens = totalsObj?.optLong("processed_tokens", totalsObj.optLong("total_tokens", 0L)) ?: 0L,
                uncachedInput = totalsObj?.optLong("uncached_input", totalsObj.optLong("input_tokens", 0L)) ?: 0L,
                cachedInput = totalsObj?.optLong("cached_input", 0L) ?: 0L,
                cacheCreation = totalsObj?.optLong("cache_creation", 0L) ?: 0L,
                output = totalsObj?.optLong("output", totalsObj.optLong("output_tokens", 0L)) ?: 0L,
                estimatedCostUsd = totalsObj?.optDouble("estimated_cost_usd", totalsObj.optDouble("cost_usd", 0.0))
                    ?.takeIf { !it.isNaN() } ?: 0.0,
                sessions = totalsObj?.optInt("sessions", 0) ?: 0,
                userMessages = totalsObj?.optInt("user_messages", 0) ?: 0,
                assistantMessages = totalsObj?.optInt("assistant_messages", 0) ?: 0,
            )
            val daily = parseUsageDaily(usageObj?.optJSONArray("daily"))
            val providers = parseUsageProviders(usageObj?.optJSONArray("providers") ?: usageObj?.optJSONArray("by_provider"))
            val starsBal = balObj?.optLong("stars_balance", balObj.optLong("stars", 0L)) ?: _state.value.usageCredits.starsBalance
            val creditsBal = balObj?.optDouble("credits_balance", balObj.optDouble("credits", 0.0))
                ?.takeIf { !it.isNaN() } ?: _state.value.usageCredits.creditsBalance
            val currency = balObj?.optNonNullString("currency", "USD")?.ifBlank { "USD" } ?: "USD"
            val txs = parseWalletTransactions(txObj?.optJSONArray("transactions") ?: txObj?.optJSONArray("items"))

            _state.update { cur ->
                if (usageEpoch.get() != capturedEpoch) {
                    cur.copy(usageCredits = cur.usageCredits.copy(loading = false))
                } else {
                    cur.copy(
                        usageCredits = cur.usageCredits.copy(
                            loading = false,
                            error = usageRes.exceptionOrNull()?.message,
                            rangeDays = days,
                            totals = totals,
                            daily = daily,
                            providers = providers,
                            starsBalance = starsBal,
                            creditsBalance = creditsBal,
                            currency = currency,
                            transactions = txs,
                            lastUpdatedMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Live Routines (Cron), Pending Approvals & Background Tasks
    // ------------------------------------------------------------------------

    fun refreshRoutinesAndTasks() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedEpoch = routinesEpoch.get()
        _state.update { it.copy(routinesTasks = it.routinesTasks.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val (cronRes, appRes, tasksRes) = withContext(Dispatchers.IO) {
                Triple(
                    hostRequestResult("telegram.server.hermesCronList"),
                    hostRequestResult("telegram.server.hermesApprovalsList"),
                    hostRequestResult("telegram.server.tasksList"),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val authErr = listOf(cronRes, appRes, tasksRes).firstNotNullOfOrNull { r ->
                r.exceptionOrNull()?.takeIf { isUnauthorizedError(it) }
            }
            if (authErr != null) {
                handleUnauthorizedSession(authErr.message ?: "HTTP 401", capturedGen)
                return@launch
            }
            val routines = cronRes.getOrNull()?.let(::parseServerRoutines) ?: _state.value.routinesTasks.routines
            val approvals = appRes.getOrNull()?.let(::parseServerApprovals) ?: _state.value.routinesTasks.approvals
            val serverTasks = tasksRes.getOrNull()?.let(::parseServerBackgroundTasks) ?: _state.value.routinesTasks.serverTasks
            _state.update { cur ->
                if (routinesEpoch.get() != capturedEpoch) {
                    cur.copy(routinesTasks = cur.routinesTasks.copy(loading = false))
                } else {
                    val localNonServer = cur.backgroundTasks.filterNot { it.kind == BackgroundTaskKind.SERVER_TASK }
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(
                            loading = false,
                            error = cronRes.exceptionOrNull()?.message,
                            routines = routines,
                            approvals = approvals,
                            serverTasks = serverTasks,
                        ),
                        backgroundTasks = localNonServer + serverTasks,
                    )
                }
            }
            billingCommunityController.refreshOrcaInbox()
        }
    }

    fun createRoutineCron(
        name: String,
        schedule: String,
        prompt: String,
        botId: Long? = null,
        timezone: String = "UTC",
        executionMode: String = "agent",
        scriptProgram: String? = null,
        inlineScript: String? = null,
        interpreter: String? = null,
        workflowJson: String? = null,
    ) {
        val cleanName = name.trim()
        val cleanPrompt = prompt.trim()
        val cleanSched = schedule.trim().ifBlank { "0 9 * * *" }
        val cleanMode = executionMode.trim().lowercase(Locale.ROOT).ifBlank { "agent" }
        val cleanTz = timezone.trim().ifBlank { "UTC" }
        val hasPayload = cleanPrompt.isNotEmpty() ||
            !scriptProgram.isNullOrBlank() ||
            !inlineScript.isNullOrBlank() ||
            !workflowJson.isNullOrBlank()
        if (cleanName.isEmpty() || !hasPayload) {
            postBanner("请填写定时任务名称与执行内容")
            return
        }
        val scheduleCheck = validateRoutineCronInterval(cleanSched)
        if (scheduleCheck.isFailure) {
            val isEn = isEnglishLanguage(_state.value.uiLanguage)
            val reason = scheduleCheck.exceptionOrNull()?.message.orEmpty()
            postBanner(
                if (isEn) {
                    reason.ifBlank { "Routine interval must be at least $ROUTINE_MIN_INTERVAL_MINUTES minutes" }
                } else {
                    "定时任务周期不合法（最小间隔 $ROUTINE_MIN_INTERVAL_MINUTES 分钟）：${reason.ifBlank { cleanSched }}"
                },
            )
            return
        }
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val payload = JSONObject()
                    .put("name", cleanName)
                    .put("schedule", cleanSched)
                    .put("prompt", cleanPrompt)
                    .put("timezone", cleanTz)
                    .put("execution_mode", cleanMode)
                    .put("executionMode", cleanMode)
                    .put("enabled", true)
                if (botId != null && botId > 0L) payload.put("botId", botId)
                scriptProgram?.takeIf { it.isNotBlank() }?.let {
                    payload.put("script_program", it)
                    payload.put("scriptProgram", it)
                }
                inlineScript?.takeIf { it.isNotBlank() }?.let {
                    payload.put("inline_script", it)
                    payload.put("inlineScript", it)
                }
                interpreter?.takeIf { it.isNotBlank() }?.let { payload.put("interpreter", it) }
                workflowJson?.takeIf { it.isNotBlank() }?.let {
                    payload.put("workflow_json", it)
                    payload.put("workflowJson", it)
                }
                hostRequestResult("telegram.server.hermesCronCreate", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val obj = resp.optJSONObject("job") ?: resp
                val item = RoutineCronItem(
                    id = obj.optNonNullString("id").ifBlank { obj.optNonNullString("job_id", "cron-${UUID.randomUUID().toString().take(6)}") },
                    name = obj.optNonNullString("name", cleanName).ifBlank { cleanName },
                    schedule = obj.optNonNullString("schedule", cleanSched).ifBlank { cleanSched },
                    prompt = obj.optNonNullString("prompt", cleanPrompt).ifBlank { cleanPrompt },
                    enabled = obj.optBoolean("enabled", true),
                    lastRunStatus = obj.optNonNullString("last_run_status"),
                    botId = botId,
                    timezone = obj.optNonNullString("timezone", cleanTz).ifBlank { cleanTz },
                    executionMode = obj.optNonNullString("execution_mode", cleanMode).ifBlank { cleanMode },
                    scriptProgram = obj.optNullableString("script_program") ?: scriptProgram,
                    inlineScript = obj.optNullableString("inline_script") ?: inlineScript,
                    interpreter = obj.optNullableString("interpreter") ?: interpreter,
                    workflowJson = obj.optNullableString("workflow_json") ?: workflowJson,
                )
                _state.update { cur ->
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(
                            routines = listOf(item) + cur.routinesTasks.routines.filterNot { it.id == item.id },
                        ),
                        toastBanner = "已创建定时任务：$cleanName",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("创建定时任务失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun toggleRoutineCron(id: String, enabled: Boolean) {
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        _state.update { cur ->
            cur.copy(
                routinesTasks = cur.routinesTasks.copy(
                    routines = cur.routinesTasks.routines.map { if (it.id == id) it.copy(enabled = enabled) else it },
                ),
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.hermesCronPatch", JSONObject().put("id", id).put("enabled", enabled))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else {
                    _state.update { cur ->
                        cur.copy(
                            routinesTasks = cur.routinesTasks.copy(
                                routines = cur.routinesTasks.routines.map { if (it.id == id) it.copy(enabled = !enabled) else it },
                            ),
                            toastBanner = "更新定时任务状态失败：${err.message ?: "网络异常"}",
                        )
                    }
                }
            }
        }
    }

    fun deleteRoutineCron(id: String) {
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        val prev = _state.value.routinesTasks.routines
        _state.update { cur ->
            cur.copy(routinesTasks = cur.routinesTasks.copy(routines = cur.routinesTasks.routines.filterNot { it.id == id }))
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.hermesCronDelete", JSONObject().put("id", id))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else _state.update { cur ->
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(routines = prev),
                        toastBanner = "删除定时任务失败：${err.message ?: "网络异常"}",
                    )
                }
            }
        }
    }

    fun runRoutineCronNow(id: String) {
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.hermesCronRun", JSONObject().put("id", id))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(
                            routines = cur.routinesTasks.routines.map {
                                if (it.id == id) it.copy(lastRunStatus = "已触发 · ${nowTimeLabel()}") else it
                            },
                        ),
                        toastBanner = "已立即触发定时任务执行",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("触发定时任务失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun decideServerApproval(id: String, approved: Boolean) {
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        val hadHermesStudioMatch = _state.value.hermesStudio.approvals.any { it.id == id }
        val hadRoutineMatch = _state.value.routinesTasks.approvals.any { it.id == id }
        val nextStatus = if (approved) "approved" else "denied"
        _state.update { cur ->
            cur.copy(
                routinesTasks = cur.routinesTasks.copy(
                    approvals = cur.routinesTasks.approvals.map {
                        if (it.id == id) it.copy(status = nextStatus) else it
                    },
                ),
                hermesStudio = cur.hermesStudio.copy(
                    approvals = cur.hermesStudio.approvals.map {
                        if (it.id == id) it.copy(status = nextStatus) else it
                    },
                ),
            )
        }
        billingCommunityController.refreshOrcaInbox()
        viewModelScope.launch {
            val hermesResult = if (hadHermesStudioMatch) {
                withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "hermes.approvalsDecide",
                        JSONObject().put("approvalId", id).put("decision", nextStatus),
                    )
                }
            } else {
                null
            }
            val serverResult = if (hadRoutineMatch || !hadHermesStudioMatch) {
                withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "telegram.server.hermesApprovalDecide",
                        JSONObject()
                            .put("id", id)
                            .put("approved", approved)
                            .put("decision", if (approved) "approve" else "deny"),
                    )
                }
            } else {
                null
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val authoritative = if (hadHermesStudioMatch && !hadRoutineMatch) {
                hermesResult ?: Result.success(JSONObject())
            } else {
                serverResult ?: hermesResult ?: Result.success(JSONObject())
            }
            authoritative.onSuccess {
                postBanner(if (approved) "已批准高风险执行请求" else "已拒绝高风险执行请求")
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("提交审批结果失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun createServerBackgroundTask(title: String, prompt: String = title, targetNodeId: String? = null) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val payload = JSONObject().put("title", clean).put("prompt", prompt.trim().ifBlank { clean })
                if (!targetNodeId.isNullOrBlank()) payload.put("targetNodeId", targetNodeId)
                hostRequestResult("telegram.server.tasksCreate", payload)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess { resp ->
                val obj = resp.optJSONObject("task") ?: resp
                val task = BackgroundTaskItem(
                    id = obj.optNonNullString("id").ifBlank { obj.optNonNullString("task_id", "task-${UUID.randomUUID().toString().take(6)}") },
                    title = obj.optNonNullString("title", clean).ifBlank { clean },
                    kind = BackgroundTaskKind.SERVER_TASK,
                    status = BackgroundTaskStatus.RUNNING,
                    detail = obj.optNonNullString("status", "running"),
                )
                _state.update { cur ->
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(serverTasks = listOf(task) + cur.routinesTasks.serverTasks),
                        backgroundTasks = listOf(task) + cur.backgroundTasks.filterNot { it.id == task.id },
                        toastBanner = "已派发后台任务：$clean",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("派发后台任务失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun approveServerBackgroundTask(taskId: String, approved: Boolean = true) {
        val capturedGen = generationFence.currentGeneration
        routinesEpoch.incrementAndGet()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.tasksApprove", JSONObject().put("taskId", taskId).put("approved", approved))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            result.onSuccess {
                _state.update { cur ->
                    val nextStatus = if (approved) BackgroundTaskStatus.RUNNING else BackgroundTaskStatus.FAILED
                    cur.copy(
                        routinesTasks = cur.routinesTasks.copy(
                            serverTasks = cur.routinesTasks.serverTasks.map {
                                if (it.id == taskId) it.copy(status = nextStatus) else it
                            },
                        ),
                        backgroundTasks = cur.backgroundTasks.map {
                            if (it.id == taskId) it.copy(status = nextStatus) else it
                        },
                        toastBanner = if (approved) "已批准后台任务继续执行" else "已中止后台任务",
                    )
                }
                billingCommunityController.refreshOrcaInbox()
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("审批后台任务失败：${err.message ?: "网络异常"}")
            }
        }
    }

    // ------------------------------------------------------------------------
    // Context Utilization & Compaction Engine (Desktop v2.1.17 + OpenBot)
    // ------------------------------------------------------------------------

    fun resolveContextUsageForChat(chatId: String): ContextUsageState {
        val snap = _state.value
        val chat = snap.chats.firstOrNull { it.id == chatId }
            ?: return snap.contextUsageByChat[chatId] ?: ContextUsageState(chatId = chatId)
        val bot = snap.fabushiBots.firstOrNull {
            (chat.peerUserId != null && it.botUserId == chat.peerUserId) ||
                matchesBotUsername(chat.username, it.username)
        }
        val messages = snap.messagesByChat[chatId].orEmpty()
        val connectedTools = snap.marketplace.connections.sumOf { it.discoveredTools.size }
        return ContextUsageEngine.computeForBotChat(
            chat = chat,
            messages = messages,
            bot = bot,
            connectedToolsCount = connectedTools,
            existing = snap.contextUsageByChat[chatId],
        )
    }

    fun openContextUsageSheet(chatId: String) {
        val computed = resolveContextUsageForChat(chatId)
        _state.update { cur ->
            cur.copy(
                contextUsageByChat = cur.contextUsageByChat + (chatId to computed),
                activeContextSheetChatId = chatId,
            )
        }
    }

    fun closeContextUsageSheet() {
        _state.update { it.copy(activeContextSheetChatId = null) }
    }

    fun compactChatContext(chatId: String, reason: ContextCompactionReason = ContextCompactionReason.MANUAL) =
        agentResilienceController.compactChatContext(chatId, reason)

    fun startNewBotChatSession(chatId: String) {
        val isZh = !isEnglishLanguage(_state.value.uiLanguage)
        val numericId = chatId.toLongOrNull()
        _state.update { cur ->
            cur.copy(
                activeContextSheetChatId = null,
                planCardByChat = cur.planCardByChat - chatId,
                chatPlansByChat = if (numericId != null) cur.chatPlansByChat - numericId else cur.chatPlansByChat,
                queuedMessagesByChat = cur.queuedMessagesByChat - chatId,
                contextUsageByChat = cur.contextUsageByChat - chatId,
            )
        }
        sendComposerMessage(chatId, "/new")
        postBanner(if (isZh) "已开启全新上下文对话 (/new)" else "Started a fresh context session (/new)")
    }

    // ------------------------------------------------------------------------
    // Staged Progress: Single-Active-Plan `ChatPlan` & Real `TurnTrace` (ZS-1, ZS-2)
    // ------------------------------------------------------------------------

    fun upsertChatPlan(chatId: String, plan: ChatPlanCardModel) =
        agentResilienceController.upsertChatPlan(chatId, plan)

    fun toggleChatPlanCollapsed(chatId: String) =
        agentResilienceController.toggleChatPlanCollapsed(chatId)

    fun openTurnTraceSheet(message: TelegramMessageItem) =
        agentResilienceController.openTurnTraceSheet(message)

    fun openTurnTraceSheet(messageId: String) =
        agentResilienceController.openTurnTraceSheetById(messageId)

    fun closeTurnTraceSheet() {
        _state.update { it.copy(activeTraceModal = null) }
    }

    fun updateTraceSearchQuery(query: String) {
        _state.update { cur ->
            val active = cur.activeTraceModal ?: return@update cur
            cur.copy(activeTraceModal = active.copy(searchQuery = query))
        }
    }

    fun toggleTraceRootCollapsed() {
        _state.update { cur ->
            val active = cur.activeTraceModal ?: return@update cur
            cur.copy(activeTraceModal = active.copy(rootCollapsed = !active.rootCollapsed))
        }
    }

    fun cycleTraceReplaySpeed() {
        _state.update { cur ->
            val active = cur.activeTraceModal ?: return@update cur
            cur.copy(activeTraceModal = active.cycleReplaySpeed())
        }
    }

    // ------------------------------------------------------------------------
    // Steerable FIFO Queue & Stop Generation (Desktop v2.0.24 / OpenBot)
    // ------------------------------------------------------------------------

    fun isBotChatBusy(chatId: String): Boolean {
        val chat = _state.value.chats.firstOrNull { it.id == chatId } ?: return false
        if (!chat.isBot) return false
        val exec = chat.botExecutionState.trim().lowercase(Locale.ROOT)
        return exec in BUSY_BOT_STATES
    }

    fun enqueueOrSendMessage(
        conversationId: String,
        rawText: String,
        silent: Boolean = false,
        scheduledAtMs: Long? = null,
    ) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        if (scheduledAtMs == null && isBotChatBusy(conversationId) && _state.value.editTarget == null) {
            enqueueBotMessage(conversationId, trimmed)
            updateDraft(conversationId, "")
        } else {
            sendComposerMessage(conversationId, trimmed, silent = silent, scheduledAtMs = scheduledAtMs)
        }
    }

    fun enqueueBotMessage(chatId: String, text: String, badgeKind: String? = null) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val item = QueuedMessageItem(
            id = "q-${UUID.randomUUID().toString().take(8)}",
            chatId = chatId,
            text = clean,
            badgeKind = QueuedMessageFormatter.detectBadgeKind(clean, badgeKind),
            sanitizedSingleLine = QueuedMessageFormatter.sanitizeSingleLine(clean),
        )
        _state.update { cur ->
            val next = cur.queuedMessagesByChat[chatId].orEmpty() + item
            cur.copy(
                queuedMessagesByChat = cur.queuedMessagesByChat + (chatId to next),
                toastBanner = if (isEnglishLanguage(cur.uiLanguage)) {
                    "Queued (${next.size} pending)"
                } else {
                    "已加入发送队列（共 ${next.size} 条待发送）"
                },
            )
        }
    }

    fun steerQueuedMessage(chatId: String, queuedId: String) {
        agentResilienceController.steerQueuedMessage(chatId, queuedId)
    }

    fun moveQueuedMessageUp(chatId: String, itemId: String) {
        agentResilienceController.moveQueuedMessageUp(chatId, itemId)
    }

    fun clearQueuedMessages(chatId: String) {
        agentResilienceController.clearQueuedMessages(chatId)
    }

    fun runQueuedMessageNow(chatId: String, itemId: String): Boolean =
        agentResilienceController.runQueuedMessageNow(chatId, itemId)

    fun moveQueuedMessage(chatId: String, queuedId: String, moveUp: Boolean) {
        _state.update { cur ->
            val list = cur.queuedMessagesByChat[chatId].orEmpty().toMutableList()
            val idx = list.indexOfFirst { it.id == queuedId }
            if (idx < 0) return@update cur
            val targetIdx = if (moveUp) idx - 1 else idx + 1
            if (targetIdx !in list.indices) return@update cur
            val item = list.removeAt(idx)
            list.add(targetIdx, item)
            cur.copy(queuedMessagesByChat = cur.queuedMessagesByChat + (chatId to list))
        }
    }

    fun editQueuedMessage(chatId: String, queuedId: String, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        _state.update { cur ->
            val updated = cur.queuedMessagesByChat[chatId].orEmpty().map {
                if (it.id == queuedId) {
                    it.copy(
                        text = clean,
                        badgeKind = QueuedMessageFormatter.detectBadgeKind(clean, it.badgeKind),
                        sanitizedSingleLine = QueuedMessageFormatter.sanitizeSingleLine(clean),
                    )
                } else it
            }
            cur.copy(queuedMessagesByChat = cur.queuedMessagesByChat + (chatId to updated))
        }
    }

    fun deleteQueuedMessage(chatId: String, queuedId: String) {
        _state.update { cur ->
            val remaining = cur.queuedMessagesByChat[chatId].orEmpty().filterNot { it.id == queuedId }
            val nextMap = if (remaining.isEmpty()) cur.queuedMessagesByChat - chatId else cur.queuedMessagesByChat + (chatId to remaining)
            cur.copy(queuedMessagesByChat = nextMap)
        }
    }

    fun stopBotGeneration(chatId: String) {
        val isZh = !isEnglishLanguage(_state.value.uiLanguage)
        _state.update { cur ->
            val updatedChats = cur.chats.map { c ->
                if (c.id == chatId) c.copy(botExecutionState = "idle", botActivityDetail = null, typingLabel = null) else c
            }
            val updatedPlans = cur.planCardByChat[chatId]?.let { plan ->
                cur.planCardByChat + (chatId to plan.copy(stopped = true))
            } ?: cur.planCardByChat
            cur.copy(
                chats = updatedChats,
                planCardByChat = updatedPlans,
                toastBanner = if (isZh) "已请求停止生成" else "Requested generation stop",
            )
        }
        val numericChatId = chatId.toLongOrNull()
        if (_state.value.isAuthenticated && numericChatId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.sendMessage",
                    JSONObject()
                        .put("chatId", numericChatId)
                        .put("text", "/stop")
                        .put("silent", true)
                        .put("clientNonce", nextClientNonce()),
                )
            }
        }
        mikaBridge?.let {
            runCatching { it.stopActiveTask() }
        }
        clearMikaUnifiedTask(chatId)
    }

    private fun drainNextQueuedMessageIfIdle(chatId: String) {
        if (chatId in _state.value.pausedQueueChats) return
        val next = _state.value.queuedMessagesByChat[chatId]?.firstOrNull() ?: return
        steerQueuedMessage(chatId, next.id)
    }

    fun toggleQueuePaused(chatId: String) {
        var nowPaused = false
        _state.update { cur ->
            nowPaused = chatId !in cur.pausedQueueChats
            val nextSet = if (nowPaused) cur.pausedQueueChats + chatId else cur.pausedQueueChats - chatId
            cur.copy(pausedQueueChats = nextSet)
        }
        if (!nowPaused) {
            if (!isBotChatBusy(chatId)) drainNextQueuedMessageIfIdle(chatId)
        }
    }

    fun stopMultiBotFloorLoop(chatId: String) {
        stopBotGeneration(chatId)
        _state.update { cur ->
            val prev = cur.multiBotFloorByChat[chatId] ?: return@update cur
            cur.copy(
                multiBotFloorByChat = cur.multiBotFloorByChat + (
                    chatId to prev.copy(
                        currentSpeaker = null,
                        loopHops = 0,
                        loopHalted = false,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                ),
            )
        }
    }

    fun resumeMultiBotFloorLoop(chatId: String) {
        _state.update { cur ->
            val prev = cur.multiBotFloorByChat[chatId] ?: return@update cur
            cur.copy(
                multiBotFloorByChat = cur.multiBotFloorByChat + (
                    chatId to prev.copy(
                        loopHops = 0,
                        loopHalted = false,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                ),
            )
        }
        val isZh = !isEnglishLanguage(_state.value.uiLanguage)
        sendComposerMessage(chatId, if (isZh) "继续下一轮协作" else "Continue next round", silent = false)
    }

    fun createOrOpenSideTopic(chatId: String, title: String) {
        val clean = title.trim().ifBlank { return }
        val localId = "topic-${System.currentTimeMillis()}"
        val topic = TelegramForumTopic(
            id = localId,
            conversationId = chatId,
            title = clean,
            iconEmoji = "💬",
            lastPreview = "",
        )
        _state.update { cur ->
            val existing = cur.topicsByChat[chatId].orEmpty()
            cur.copy(
                topicsByChat = cur.topicsByChat + (chatId to (existing + topic)),
                activeTopicId = localId,
            )
        }
        val numericId = chatId.toLongOrNull()
        if (_state.value.isAuthenticated && numericId != null) {
            val capturedGen = generationFence.currentGeneration
            viewModelScope.launch {
                val params = JSONObject()
                    .put("chatId", numericId)
                    .put("title", clean)
                    .put("iconEmoji", "💬")
                val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.createTopic", params) }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                res.onSuccess { resp ->
                    val topicObj = resp.optJSONObject("topic") ?: resp
                    val serverId = topicObj.optLong("id", 0L).takeIf { it > 0L }?.toString()
                        ?: topicObj.optNullableString("id")
                    if (!serverId.isNullOrBlank()) {
                        _state.update { cur ->
                            val updatedTopics = cur.topicsByChat[chatId].orEmpty().map {
                                if (it.id == localId) it.copy(id = serverId) else it
                            }
                            cur.copy(
                                topicsByChat = cur.topicsByChat + (chatId to updatedTopics),
                                activeTopicId = if (cur.activeTopicId == localId) serverId else cur.activeTopicId,
                            )
                        }
                    }
                    refreshServerTopics(chatId, pendingCreatedTitle = clean)
                }.onFailure { err ->
                    postBanner("创建话题失败：${err.message}")
                }
            }
        }
    }

    fun deleteLocalForumTopic(chatId: String, topicId: String) {
        _state.update { cur ->
            val remaining = cur.topicsByChat[chatId].orEmpty().filterNot { it.id == topicId }
            cur.copy(
                topicsByChat = cur.topicsByChat + (chatId to remaining),
                activeTopicId = if (cur.activeTopicId == topicId) null else cur.activeTopicId,
            )
        }
    }

    fun branchSideThreadFromMessage(chatId: String, msg: TelegramMessageItem) {
        val snippet = msg.text.lineSequence().firstOrNull()?.trim()?.take(24)
            ?.takeIf { it.isNotBlank() }
            ?: if (isEnglishLanguage(_state.value.uiLanguage)) "Side Thread" else "支线讨论"
        createOrOpenSideTopic(chatId, snippet)
    }

    // ------------------------------------------------------------------------
    // Antigravity-Style Background Tasks & Active Sleep (Desktop v2.1.18)
    // ------------------------------------------------------------------------

    fun wakeBackgroundTask(taskId: String) {
        val task = _state.value.backgroundTasks.firstOrNull { it.id == taskId } ?: return
        val isZh = !isEnglishLanguage(_state.value.uiLanguage)
        _state.update { cur ->
            cur.copy(
                backgroundTasks = cur.backgroundTasks.map {
                    if (it.id == taskId) it.copy(status = BackgroundTaskStatus.RUNNING, detail = if (isZh) "已提前唤醒" else "Woken up") else it
                },
                toastBanner = if (isZh) "已唤醒后台任务：${task.title}" else "Woke background task: ${task.title}",
            )
        }
        val cid = task.chatId
        if (!cid.isNullOrBlank()) {
            sendComposerMessage(cid, if (isZh) "请立即汇报当前进度" else "Wake up and report progress", silent = true)
        }
    }

    fun stopBackgroundTask(taskId: String) {
        val task = _state.value.backgroundTasks.firstOrNull { it.id == taskId } ?: return
        if (task.kind == BackgroundTaskKind.MIKA_PHONE) {
            mikaBridge?.let { runCatching { it.stopActiveTask() } }
            clearMikaUnifiedTask(task.chatId ?: task.id.removePrefix("mika-"))
        }
        if (task.kind == BackgroundTaskKind.SERVER_TASK) {
            approveServerBackgroundTask(taskId, approved = false)
        }
        _state.update { cur ->
            cur.copy(
                routinesTasks = cur.routinesTasks.copy(
                    serverTasks = cur.routinesTasks.serverTasks.filterNot { it.id == taskId },
                ),
                backgroundTasks = cur.backgroundTasks.filterNot { it.id == taskId },
                toastBanner = if (isEnglishLanguage(cur.uiLanguage)) "Stopped ${task.title}" else "已停止后台任务：${task.title}",
            )
        }
        billingCommunityController.refreshOrcaInbox()
    }

    private fun syncActiveSleepBackgroundTask(chatId: String, title: String, execState: String, detail: String?) {
        val taskId = "sleep-$chatId"
        val lower = execState.trim().lowercase()
        _state.update { cur ->
            if (lower in setOf("sleeping", "active_sleep", "waiting", "watching")) {
                val status = if (lower in setOf("sleeping", "active_sleep")) {
                    BackgroundTaskStatus.SLEEPING
                } else {
                    BackgroundTaskStatus.WAITING
                }
                val item = BackgroundTaskItem(
                    id = taskId,
                    chatId = chatId,
                    title = title,
                    kind = BackgroundTaskKind.ACTIVE_SLEEP_WATCH,
                    status = status,
                    detail = detail.orEmpty(),
                )
                cur.copy(backgroundTasks = cur.backgroundTasks.filterNot { it.id == taskId } + item)
            } else {
                cur.copy(backgroundTasks = cur.backgroundTasks.filterNot { it.id == taskId })
            }
        }
    }

    // ------------------------------------------------------------------------
    // Interactive ask_ui Card Resolution (OpenBot / Desktop OB-F15)
    // ------------------------------------------------------------------------

    private fun tryHandleMikaAskUiResponse(
        conversationId: String,
        messageId: String,
        optionId: String?,
        optionLabel: String?,
        formValues: Map<String, String>,
    ): Boolean {
        val curMsg = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId }
        val isMikaMessage = messageId.startsWith("mika-") || curMsg?.mikaAskId != null || curMsg?.mikaTaskId != null
        if (!isMikaMessage) return false
        val block = _state.value.askUiBlocksByMessage[messageId] ?: curMsg?.askUiBlock ?: return false
        if (AgentPayloadParsers.validateAskUiBlock(block).isFailure) return false

        val threadId = curMsg?.mikaTaskId?.takeIf { it.isNotBlank() } ?: conversationId
        val askId = curMsg?.mikaAskId
        when (optionId) {
            "approve" -> resolveMikaConfirmation(approved = true, threadId = threadId, askId = askId)
            "decline" -> resolveMikaConfirmation(approved = false, threadId = threadId, askId = askId)
            "open_workspace" -> navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
            "stop_task" -> {
                mikaBridge?.let { runCatching { it.stopActiveTask() } }
                clearMikaUnifiedTask(threadId)
                postBanner("已向 Mika 手机智能体发送停止信号")
            }
            else -> {
                val answer = formValues["answer"]?.trim()
                    ?: formValues.values.firstOrNull { it.isNotBlank() }?.trim()
                if (!answer.isNullOrBlank()) {
                    answerMikaInput(answer, threadId = threadId, askId = askId)
                } else {
                    return false
                }
            }
        }
        val maskedValues = AgentPayloadParsers.maskSecretFields(formValues, block.fields)
        val updatedBlock = block.copy(
            status = "submitted",
            resolvedSelection = optionLabel ?: optionId ?: "已提交",
            resolvedValues = maskedValues,
        )
        updateMessageInChat(conversationId, messageId) { msg ->
            msg.copy(
                askUiBlock = updatedBlock,
                mikaRequiresConfirmation = false,
            )
        }
        _state.update { cur ->
            cur.copy(askUiBlocksByMessage = cur.askUiBlocksByMessage + (messageId to updatedBlock))
        }
        return true
    }

    fun resolveAskUiBlock(conversationId: String, messageId: String, option: AskUiOption) {
        if (tryHandleMikaAskUiResponse(conversationId, messageId, option.id, option.label, emptyMap())) {
            return
        }
        agentResilienceController.resolveAskUiBlock(conversationId, messageId, option)
    }

    fun submitAskUiResponse(
        conversationId: String,
        messageId: String,
        optionId: String? = null,
        formValues: Map<String, String> = emptyMap(),
    ): Boolean {
        val curMsg = _state.value.messagesByChat[conversationId]?.firstOrNull { it.id == messageId }
        val block = _state.value.askUiBlocksByMessage[messageId] ?: curMsg?.askUiBlock
        val optLabel = optionId?.let { oid -> block?.options?.firstOrNull { it.id == oid }?.label }
        if (tryHandleMikaAskUiResponse(conversationId, messageId, optionId, optLabel, formValues)) {
            return true
        }
        return agentResilienceController.submitAskUiResponse(conversationId, messageId, optionId, formValues)
    }

    // ------------------------------------------------------------------------
    // Desktop v2.2.6+ Flagship Alignment Facades (M3 -> M4/M5)
    // ------------------------------------------------------------------------

    fun hydrateLocalCardsForChat(chatId: Long) = agentResilienceController.hydrateLocalCards(chatId)

    fun upsertLocalCard(
        chatId: Long,
        cardKind: String,
        payloadJson: JSONObject,
        cardId: String? = null,
        anchorRemoteMsgId: Long = 0L,
        status: String = "AwaitingUser",
        allowOverwriteTerminal: Boolean = false,
    ) {
        agentResilienceController.upsertLocalCard(
            chatId = chatId,
            cardKind = cardKind,
            payloadJson = payloadJson,
            cardId = cardId,
            anchorRemoteMsgId = anchorRemoteMsgId,
            status = status,
            allowOverwriteTerminal = allowOverwriteTerminal,
        )
        billingCommunityController.refreshOrcaInbox()
    }

    fun updateLocalCardStatus(chatId: Long, cardId: String, status: String, payloadJson: JSONObject? = null) {
        agentResilienceController.updateLocalCardStatus(chatId, cardId, status, payloadJson)
        billingCommunityController.refreshOrcaInbox()
    }

    fun deleteLocalCard(chatId: Long, cardId: String) {
        agentResilienceController.deleteLocalCard(chatId, cardId)
        billingCommunityController.refreshOrcaInbox()
    }

    fun diagnoseMarketplaceConnection(connectionId: String, targetChatId: Long? = null) {
        agentResilienceController.diagnoseMarketplaceConnection(connectionId, targetChatId)
    }

    fun reconnectMarketplaceConnection(
        connectionId: String,
        authCode: String? = null,
        credential: String? = null,
        targetChatId: Long? = null,
    ) {
        agentResilienceController.reconnectMarketplaceConnection(connectionId, authCode, credential, targetChatId)
        if (authCode.isNullOrBlank() && credential.isNullOrBlank()) {
            val matchingReauthUrl = _state.value.localCardsByChat.values.flatten()
                .filterNot { it.terminal }
                .firstNotNullOfOrNull { card ->
                    runCatching {
                        val obj = JSONObject(card.payloadJson)
                        val cid = obj.optNullableString("connectionId") ?: obj.optNullableString("connection_id")
                        if (cid.equals(connectionId, ignoreCase = true)) {
                            obj.optNullableString("reauthUrl") ?: obj.optNullableString("authorizeUrl")
                        } else null
                    }.getOrNull()
                }
            if (matchingReauthUrl != null && isSafeInChatBrowserUrl(matchingReauthUrl)) {
                openInChatBrowser(matchingReauthUrl, connectionId, isOAuthFlow = true)
            }
        }
    }

    fun sanitizeDiagnosticError(raw: String, maxChars: Int = 1000): String =
        agentResilienceController.sanitizeError(raw, maxChars)

    fun nextResilienceAttempt(scopeKey: String): Pair<Long, Long>? =
        agentResilienceController.nextAttempt(scopeKey)

    fun checkResilienceAttempt(scopeKey: String, attemptId: Long, epoch: Long? = null): Boolean =
        agentResilienceController.checkAttempt(scopeKey, attemptId, epoch)

    fun setSelectedReasoningEffort(effort: ReasoningEffortLevel) {
        _state.update { it.copy(selectedReasoningEffort = effort) }
    }

    internal fun computeAvailableModels(cur: TelegramUiState): List<LiveModelOption> {
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<LiveModelOption>()
        // 1. Live configured Magpie providers
        cur.magpieGateway.presets.filter { it.configured }.forEach { preset ->
            val mid = preset.flagshipModel.trim()
            if (mid.isNotEmpty() && seen.add("${preset.id}:$mid")) {
                result += LiveModelOption(
                    modelId = mid,
                    providerId = preset.id,
                    providerName = preset.name,
                    protocol = preset.protocol,
                    region = preset.region,
                    isLiveDiscovered = true,
                    configured = true,
                )
            }
        }
        // 2. Live server bot preferred models
        cur.fabushiBots.forEach { bot ->
            val mid = bot.preferredModel.trim()
            if (mid.isNotEmpty() && seen.add("bot:$mid")) {
                result += LiveModelOption(
                    modelId = mid,
                    providerId = "server",
                    providerName = bot.displayName.ifBlank { "Server Bot" },
                    isLiveDiscovered = true,
                    configured = true,
                )
            }
        }
        // 3. Live billing BYOK models
        cur.billingState.byokProviders.forEach { byok ->
            byok.models.forEach { mid ->
                val clean = mid.trim()
                if (clean.isNotEmpty() && seen.add("${byok.slug}:$clean")) {
                    result += LiveModelOption(
                        modelId = clean,
                        providerId = byok.slug,
                        providerName = byok.displayName,
                        protocol = byok.protocol,
                        isLiveDiscovered = true,
                        configured = byok.enabled,
                    )
                }
            }
        }
        // 4. Mika main model if active
        val mikaModel = cur.mikaSnapshot.mainModelLabel.trim()
        if (mikaModel.isNotEmpty() && seen.add("mika:$mikaModel")) {
            result += LiveModelOption(
                modelId = mikaModel,
                providerId = "mika",
                providerName = "Mika On-Device",
                isLiveDiscovered = true,
                configured = true,
            )
        }
        return result
    }

    // V51 Billing facades
    fun refreshBillingOverview(workspaceId: String? = null) = billingCommunityController.refreshBillingOverview(workspaceId)
    fun checkoutSubscription(planId: String, rail: String, seats: Int = 1, returnUrl: String? = null) =
        billingCommunityController.checkoutSubscription(planId, rail, seats, returnUrl)
    fun checkoutCredits(amountCents: Long, rail: String, returnUrl: String? = null) =
        billingCommunityController.checkoutCredits(amountCents, rail, returnUrl)
    suspend fun verifyGooglePlayIap(productId: String, purchaseToken: String, orderId: String? = null): Result<JSONObject> =
        billingCommunityController.verifyGooglePlayIap(productId, purchaseToken, orderId)
    fun paySubscriptionWithCredit(planId: String, seats: Int = 1) = billingCommunityController.paySubscriptionWithCredit(planId, seats)
    fun cancelSubscription(reason: String? = null, immediate: Boolean = false) = billingCommunityController.cancelSubscription(reason, immediate)
    fun updateExtraUsage(enabled: Boolean, monthlyCapCents: Long? = null) = billingCommunityController.updateExtraUsage(enabled, monthlyCapCents)
    fun updateAutoRecharge(enabled: Boolean, thresholdCents: Long? = null, amountCents: Long? = null) =
        billingCommunityController.updateAutoRecharge(enabled, thresholdCents, amountCents)
    fun updateBillingPreferences(
        extraUsageEnabled: Boolean? = null,
        monthlyCapCents: Long? = null,
        autoRechargeEnabled: Boolean? = null,
        autoRechargeThresholdCents: Long? = null,
        autoRechargeAmountCents: Long? = null,
    ) = billingCommunityController.updateBillingPreferences(
        extraUsageEnabled,
        monthlyCapCents,
        autoRechargeEnabled,
        autoRechargeThresholdCents,
        autoRechargeAmountCents,
    )
    fun redeemBillingCode(code: String) = billingCommunityController.redeemBillingCode(code)
    fun refreshBudgets(workspaceId: String? = null) = billingCommunityController.refreshBudgets(workspaceId)
    fun upsertBudget(name: String, monthlyLimitCents: Long, workspaceId: String? = null, policyId: String? = null, alertThresholdPct: Int = 80) =
        billingCommunityController.upsertBudget(name, monthlyLimitCents, workspaceId, policyId, alertThresholdPct)
    fun deleteBudget(policyId: String) = billingCommunityController.deleteBudget(policyId)
    fun refreshApiKeys(workspaceId: String? = null) = billingCommunityController.refreshApiKeys(workspaceId)
    fun createApiKey(name: String, scopes: List<String>, expiresInDays: Int? = null, workspaceId: String? = null) =
        billingCommunityController.createApiKey(name, scopes, expiresInDays, workspaceId)
    fun revokeApiKey(keyId: String) = billingCommunityController.revokeApiKey(keyId)
    fun refreshByokProviders(workspaceId: String? = null) = billingCommunityController.refreshByokProviders(workspaceId)
    fun upsertByokProvider(slug: String, protocol: String, baseUrl: String, apiKey: String?, displayName: String? = null, models: List<String> = emptyList()) =
        billingCommunityController.upsertByokProvider(slug, protocol, baseUrl, apiKey, displayName, models)
    fun deleteByokProvider(slug: String) = billingCommunityController.deleteByokProvider(slug)
    fun exportBillingUsageCsv(days: Int = 30) = billingCommunityController.exportBillingUsageCsv(days)
    fun clearLastCreatedApiKeySecret() = billingCommunityController.clearLastCreatedApiKeySecret()
    fun clearLastCheckoutUrl() = billingCommunityController.clearLastCheckoutUrl()
    fun clearLastExportedCsv() = billingCommunityController.clearLastExportedCsv()

    // Bluesky / ATProto Community facades
    fun setCommunityTheme(mode: CommunityThemeMode) = billingCommunityController.setCommunityTheme(mode)
    fun refreshCommunityFeeds() = billingCommunityController.refreshCommunityFeeds()
    fun refreshCommunityLists(actor: String? = null) = billingCommunityController.refreshCommunityLists(actor)
    fun loadCommunityFeed(
        feedUri: String? = null,
        cursor: String? = null,
        limit: Int = 30,
        append: Boolean = false,
        actor: String? = null,
        listId: String? = null,
        tab: String? = null,
        sort: String? = null,
    ) = billingCommunityController.loadCommunityFeed(feedUri, cursor, limit, append, actor, listId, tab, sort)
    fun loadCommunityProfilePosts(actor: String, limit: Int = 30) =
        billingCommunityController.loadCommunityProfilePosts(actor, limit)
    fun loadPostThread(uri: String, depth: Int = 6) = billingCommunityController.loadPostThread(uri, depth)
    fun createCommunityPost(
        text: String,
        replyToUri: String? = null,
        quoteUri: String? = null,
        mediaIds: List<String> = emptyList(),
        threadgate: String? = null,
        postgate: String? = null,
    ) = billingCommunityController.createCommunityPost(text, replyToUri, quoteUri, mediaIds, threadgate, postgate)
    fun deleteCommunityPost(uri: String) = billingCommunityController.deleteCommunityPost(uri)
    fun toggleCommunityLike(uri: String) = billingCommunityController.toggleCommunityLike(uri)
    fun toggleCommunityRepost(uri: String) = billingCommunityController.toggleCommunityRepost(uri)
    fun toggleCommunityBookmark(uri: String) = billingCommunityController.toggleCommunityBookmark(uri)
    fun refreshCommunityNotifications(cursor: String? = null) = billingCommunityController.refreshCommunityNotifications(cursor)
    fun searchCommunity(query: String, cursor: String? = null) = billingCommunityController.searchCommunity(query, cursor)
    fun loadCommunityProfile(actor: String) = billingCommunityController.loadCommunityProfile(actor)
    fun toggleCommunityFollow(actor: String, follow: Boolean) = billingCommunityController.toggleCommunityFollow(actor, follow)
    fun refreshCommunityBookmarks() = billingCommunityController.refreshCommunityBookmarks()
    fun refreshCommunityBots() = billingCommunityController.refreshCommunityBots()
    fun reportCommunityContent(postId: String, reasonType: String = "other", reason: String = "") =
        billingCommunityController.reportCommunityContent(postId, reasonType, reason)
    fun translateCommunityPost(post: CommunityPostItem) =
        billingCommunityController.translateCommunityPost(post)

    // Apple Content Hub & Creations facades
    fun loadCatalog(category: String = "all", query: String? = null) = billingCommunityController.loadCatalog(category, query)
    fun updateCatalogItemState(itemId: String, progressPercent: Int? = null, bookmarked: Boolean? = null, played: Boolean? = null) =
        billingCommunityController.updateCatalogItemState(itemId, progressPercent, bookmarked, played)
    fun loadCatalogLeaderboard(itemId: String, limit: Int = 20) =
        billingCommunityController.loadCatalogLeaderboard(itemId, limit)
    fun submitCatalogReview(itemId: String, rating: Int, title: String? = null, comment: String = "") =
        billingCommunityController.submitCatalogReview(itemId, rating, title, comment)
    fun playOrToggleCatalogMusicTrack(item: CatalogItemModel) =
        billingCommunityController.playOrToggleCatalogMusicTrack(item)
    fun toggleNowPlayingPlayback() = billingCommunityController.toggleNowPlayingPlayback()
    fun stopNowPlayingTrack() = billingCommunityController.stopCatalogMusicPlayback(clearState = true)
    fun setNowPlayingTrack(track: NowPlayingTrackState?) = billingCommunityController.setNowPlayingTrack(track)
    fun refreshCreations() = billingCommunityController.refreshCreations()
    fun createCreation(kind: String, title: String, summary: String = "", payload: JSONObject = JSONObject()) =
        billingCommunityController.createCreation(kind, title, summary, payload)
    fun updateCreation(
        creationId: String,
        title: String? = null,
        summary: String? = null,
        visibility: String? = null,
        expectedRevision: Int? = null,
        payload: JSONObject? = null,
    ) = billingCommunityController.updateCreation(creationId, title, summary, visibility, expectedRevision, payload)
    fun submitCreationForReview(creationId: String) = billingCommunityController.submitCreationForReview(creationId)
    fun unpublishCreation(creationId: String) = billingCommunityController.unpublishCreation(creationId)

    // Custom JSON Theme facades
    fun validateCustomThemeJson(json: String): Result<JSONObject> = billingCommunityController.validateCustomThemeJson(json)
    fun saveCustomThemeJson(json: String, id: String? = null) = billingCommunityController.saveCustomThemeJson(json, id)
    fun refreshCustomThemes() = billingCommunityController.refreshCustomThemes()
    fun deleteCustomTheme(id: String) {
        if (_state.value.themeSettings.activeCustomThemeId == id) {
            updateThemeSettings {
                it.copy(
                    activeCustomThemeId = null,
                    customThemePalette = emptyMap(),
                    customThemeAppearance = null,
                )
            }
        }
        billingCommunityController.deleteCustomTheme(id)
    }

    // IM Parity facades
    fun fetchInstantView(url: String) = billingCommunityController.fetchInstantView(url)
    fun closeInstantView() = billingCommunityController.closeInstantView()
    fun refreshScheduledMessages(chatId: String) = billingCommunityController.refreshScheduledMessages(chatId)
    fun sendScheduledMessage(chatId: String, text: String, scheduledAtMs: Long, sendWhenOnline: Boolean = false) =
        billingCommunityController.sendScheduledMessage(chatId, text, scheduledAtMs, sendWhenOnline)
    fun sendScheduledMessageNow(chatId: String, messageId: String) = billingCommunityController.sendScheduledMessageNow(chatId, messageId)
    fun refreshServerTopics(chatId: String, pendingCreatedTitle: String? = null) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listTopics", JSONObject().put("chatId", numericId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("topics") ?: JSONArray()
                val topics = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val tid = o.optLong("id", 0L).takeIf { it > 0L }?.toString()
                            ?: o.optNullableString("id")
                            ?: continue
                        add(
                            TelegramForumTopic(
                                id = tid,
                                conversationId = chatId,
                                title = o.optNullableString("title") ?: "Topic #$tid",
                                iconEmoji = o.optNullableString("icon_emoji")
                                    ?: o.optNullableString("iconEmoji")
                                    ?: "💡",
                                isPinned = o.optBoolean("is_pinned", false),
                                isClosed = o.optBoolean("is_closed", false),
                            ),
                        )
                    }
                }
                _state.update { cur ->
                    val prevTopics = cur.topicsByChat[chatId].orEmpty()
                    val reconciledActive = if (cur.activeChatId == chatId) {
                        reconcileActiveTopicAfterRefresh(
                            previousTopics = prevTopics,
                            refreshedTopics = topics,
                            activeTopicId = cur.activeTopicId,
                            pendingTitle = pendingCreatedTitle,
                        )
                    } else {
                        cur.activeTopicId
                    }
                    cur.copy(
                        topicsByChat = cur.topicsByChat + (chatId to topics),
                        activeTopicId = reconciledActive,
                    )
                }
            }
        }
    }

    fun createServerTopic(chatId: String, title: String, iconEmoji: String = "💡", iconColor: Long? = null) {
        val numericId = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("chatId", numericId).put("title", title).put("iconEmoji", iconEmoji)
            iconColor?.let { params.put("iconColor", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.createTopic", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { refreshServerTopics(chatId, pendingCreatedTitle = title) }
                .onFailure { err -> postBanner("创建话题失败：${err.message}") }
        }
    }
    fun refreshServerStories() = billingCommunityController.refreshServerStories()

    // Orca "Needs You" Inbox facades
    fun refreshOrcaInbox() = billingCommunityController.refreshOrcaInbox()
    fun toggleOrcaFyiCollapsed() = billingCommunityController.toggleOrcaFyiCollapsed()

    fun handleOrcaInboxDecision(item: OrcaInboxItem, approved: Boolean) {
        val isEn = isEnglishLanguage(_state.value.uiLanguage)
        when (item.kind.trim().lowercase(java.util.Locale.ROOT)) {
            "mika_confirmation" -> {
                resolveMikaConfirmation(approved = approved, threadId = item.mikaThreadId ?: item.chatId, askId = item.mikaAskId)
            }
            "mika_input" -> {
                val threadId = item.mikaThreadId?.takeIf { it.isNotBlank() } ?: item.chatId?.takeIf { it.isNotBlank() }
                if (approved) {
                    if (!threadId.isNullOrBlank()) {
                        openChat(threadId)
                    } else {
                        navigateTo(TelegramSubScreen.MIKA_WORKSPACE)
                    }
                } else {
                    mikaBridge?.let { runCatching { it.stopActiveTask() } }
                    clearMikaUnifiedTask(threadId)
                    _state.update { cur ->
                        val snap = cur.mikaSnapshot
                        val clearAsk = item.mikaAskId == null || snap.pendingAskId == item.mikaAskId
                        cur.copy(
                            mikaSnapshot = snap.copy(
                                pendingInputPrompt = null,
                                pendingAskId = if (clearAsk) null else snap.pendingAskId,
                            ),
                        )
                    }
                    postBanner(if (isEn) "Dismissed Mika input request" else "已取消 Mika 输入请求")
                }
            }
            "approval" -> {
                val apprId = item.approvalId ?: item.id.removePrefix("appr-").removePrefix("hermes-appr-")
                if (apprId.isNotBlank()) {
                    decideServerApproval(apprId, approved)
                }
            }
            "task_attention" -> {
                val rawTaskId = item.taskId?.takeIf { it.isNotBlank() } ?: item.id.removePrefix("task-")
                val task = _state.value.backgroundTasks.firstOrNull { it.id == rawTaskId }
                if (approved) {
                    if (task?.kind == BackgroundTaskKind.SERVER_TASK) {
                        _state.update { cur ->
                            cur.copy(
                                routinesTasks = cur.routinesTasks.copy(
                                    serverTasks = cur.routinesTasks.serverTasks.map {
                                        if (it.id == rawTaskId) it.copy(status = BackgroundTaskStatus.RUNNING) else it
                                    },
                                ),
                                backgroundTasks = cur.backgroundTasks.map {
                                    if (it.id == rawTaskId) it.copy(status = BackgroundTaskStatus.RUNNING) else it
                                },
                            )
                        }
                        approveServerBackgroundTask(rawTaskId, approved = true)
                    } else {
                        wakeBackgroundTask(rawTaskId)
                    }
                } else {
                    stopBackgroundTask(rawTaskId)
                }
            }
            "connector_reauth" -> {
                val connId = item.connectionId ?: item.id.removePrefix("conn-reauth-")
                if (approved && connId.isNotBlank()) {
                    reconnectMarketplaceConnection(connId, targetChatId = item.chatId?.toLongOrNull())
                } else if (!approved) {
                    val cid = item.chatId?.toLongOrNull()
                    if (!item.cardId.isNullOrBlank() && cid != null) {
                        _state.update { cur ->
                            val updated = cur.localCardsByChat[cid].orEmpty().map { c ->
                                if (c.cardId == item.cardId) c.copy(status = "dismissed", terminal = true) else c
                            }
                            cur.copy(localCardsByChat = cur.localCardsByChat + (cid to updated))
                        }
                        updateLocalCardStatus(cid, item.cardId, "dismissed")
                    } else if (connId.isNotBlank()) {
                        _state.update { cur ->
                            cur.copy(
                                marketplace = cur.marketplace.copy(
                                    connections = cur.marketplace.connections.map { conn ->
                                        if (conn.appId.equals(connId, ignoreCase = true) && conn.status.equals("needs_reauth", ignoreCase = true)) {
                                            conn.copy(status = "reauth_dismissed")
                                        } else conn
                                    },
                                ),
                            )
                        }
                        postBanner(
                            if (isEn) {
                                "Dismissed reconnect reminder for $connId — reconnect anytime in Marketplace"
                            } else {
                                "已忽略 $connId 的重连提醒，可随时在应用市场中重新连接"
                            },
                        )
                    } else {
                        navigateTo(TelegramSubScreen.MARKETPLACE)
                    }
                }
            }
            "takeover" -> {
                if (approved && !item.chatId.isNullOrBlank()) {
                    openChat(item.chatId)
                } else if (!approved && !item.cardId.isNullOrBlank()) {
                    val cid = item.chatId?.toLongOrNull()
                    if (cid != null) {
                        _state.update { cur ->
                            val updated = cur.localCardsByChat[cid].orEmpty().map { c ->
                                if (c.cardId == item.cardId) c.copy(status = "dismissed", terminal = true) else c
                            }
                            cur.copy(localCardsByChat = cur.localCardsByChat + (cid to updated))
                        }
                        updateLocalCardStatus(cid, item.cardId, "dismissed")
                    }
                }
            }
            else -> {
                if (approved && !item.chatId.isNullOrBlank()) openChat(item.chatId)
            }
        }
        billingCommunityController.refreshOrcaInbox()
    }

    // ------------------------------------------------------------------------
    // Desktop v2.7.1 Flagship Parity Facades (R7, R9, R11, R12, R13, R14)
    // ------------------------------------------------------------------------

    fun refreshChatsFromServer() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        val capturedChatsEpoch = chatsEpoch.get()
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listChats").map { resp -> parseServerChats(resp) }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { parsed ->
                _state.update { cur ->
                    val merged = mergeServerChats(cur.chats, parsed, capturedChatsEpoch)
                    cur.copy(chats = sortTelegramChats(syncFabushiBotsToChats(merged, cur.fabushiBots)))
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
            }
        }
    }

    // R12 Billing Portal & Go Usage facades
    fun openBillingPortal() = billingCommunityController.openBillingPortal()
    fun refreshGoUsage() = billingCommunityController.refreshGoUsage()

    // R13 Community Trending, Algo-Prefs & Tabs facades
    fun refreshCommunityTrendingAndAlgoPrefs() = billingCommunityController.refreshCommunityTrendingAndAlgoPrefs()
    fun updateCommunityAlgoPrefs(prefs: CommunityAlgoPrefsUi) = billingCommunityController.updateCommunityAlgoPrefs(prefs)
    fun selectCommunityTab(tab: String) = billingCommunityController.selectCommunityTab(tab)

    // R11 Scheduled Message edit/delete facades
    fun updateScheduledMessage(chatId: String, msgId: String, text: String?, scheduleAtMs: Long?) =
        billingCommunityController.updateScheduledMessage(chatId, msgId, text, scheduleAtMs)
    fun deleteScheduledMessage(chatId: String, msgId: String) =
        billingCommunityController.deleteScheduledMessage(chatId, msgId)

    // ========================================================================
    // R9: Unified Internal Workflows & Cron Execution History
    // ========================================================================

    fun refreshWorkflows(botId: Long? = null, enabledOnly: Boolean = false) {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(workflowsState = cur.workflowsState.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val params = JSONObject()
            botId?.takeIf { it > 0L }?.let { params.put("botId", it.toString()) }
            if (enabledOnly) params.put("enabledOnly", true)
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.list", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val items = parseWorkflowList(resp)
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            loading = false,
                            error = null,
                            workflows = items,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                } else {
                    _state.update { cur ->
                        cur.copy(workflowsState = cur.workflowsState.copy(loading = false, error = err.message))
                    }
                }
            }
        }
    }

    fun createOrUpdateWorkflow(
        id: String? = null,
        name: String,
        description: String = "",
        schedule: String? = null,
        timezone: String = "UTC",
        executionMode: String = "workflow",
        definitionJson: String = "{}",
        botId: Long? = null,
        enabled: Boolean = true,
    ) {
        val cleanName = name.trim().ifBlank {
            postBanner("请填写工作流名称")
            return
        }
        val cleanId = id?.trim()?.takeIf { it.isNotEmpty() }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val payload = JSONObject()
                .put("name", cleanName)
                .put("description", description.trim())
                .put("timezone", timezone.trim().ifBlank { "UTC" })
                .put("execution_mode", executionMode.trim().ifBlank { "workflow" })
                .put("enabled", enabled)
            schedule?.trim()?.takeIf { it.isNotEmpty() }?.let { payload.put("schedule", it) }
            botId?.takeIf { it > 0L }?.let { payload.put("bot_id", it) }
            runCatching { JSONObject(definitionJson.ifBlank { "{}" }) }.getOrNull()?.let { def ->
                payload.put("definition", def)
                if (def.has("steps")) payload.put("steps", def.opt("steps"))
            }
            val method = if (cleanId != null) {
                payload.put("workflowId", cleanId)
                "workflows.update"
            } else {
                "workflows.create"
            }
            val res = withContext(Dispatchers.IO) { hostRequestResult(method, payload) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val obj = resp.optJSONObject("workflow") ?: resp
                val parsed = parseWorkflowObj(obj, fallbackName = cleanName)
                _state.update { cur ->
                    val nextList = if (parsed != null) {
                        listOf(parsed) + cur.workflowsState.workflows.filterNot { it.id == parsed.id }
                    } else cur.workflowsState.workflows
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            workflows = nextList,
                            selectedWorkflowId = parsed?.id ?: cur.workflowsState.selectedWorkflowId,
                            error = null,
                        ),
                        toastBanner = if (cleanId != null) "已更新工作流：$cleanName" else "已创建工作流：$cleanName",
                    )
                }
            }.onFailure { err ->
                if (isUnauthorizedError(err)) handleUnauthorizedSession(err.message ?: "HTTP 401", capturedGen)
                else postBanner("保存工作流失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun validateWorkflow(definitionJson: String) {
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val body = runCatching { JSONObject(definitionJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.validate", JSONObject().put("workflow", body)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val valid = resp.optBoolean("valid", resp.optBoolean("ok", true))
                val msg = resp.optNullableString("message") ?: if (valid) "工作流定义校验通过" else "工作流定义校验失败"
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            lastValidationValid = valid,
                            lastValidationMessage = msg,
                        ),
                        toastBanner = msg,
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            lastValidationValid = false,
                            lastValidationMessage = err.message ?: "校验失败",
                        ),
                    )
                }
            }
        }
    }

    fun deleteWorkflow(id: String) {
        val cleanId = id.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.delete", JSONObject().put("workflowId", cleanId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            workflows = cur.workflowsState.workflows.filterNot { it.id == cleanId },
                            runsByWorkflowId = cur.workflowsState.runsByWorkflowId - cleanId,
                            selectedWorkflowId = cur.workflowsState.selectedWorkflowId?.takeUnless { it == cleanId },
                        ),
                        toastBanner = "已删除工作流",
                    )
                }
            }.onFailure { err ->
                postBanner("删除工作流失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun runWorkflow(id: String, dryRun: Boolean = false) {
        val cleanId = id.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("workflowId", cleanId).put("dryRun", dryRun)
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.run", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val run = parseWorkflowRunObj(resp.optJSONObject("run") ?: resp, cleanId)
                _state.update { cur ->
                    val existing = cur.workflowsState.runsByWorkflowId[cleanId].orEmpty()
                    val nextRuns = if (run != null) listOf(run) + existing.filterNot { it.runId == run.runId } else existing
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            runsByWorkflowId = cur.workflowsState.runsByWorkflowId + (cleanId to nextRuns),
                            selectedRunDetail = run ?: cur.workflowsState.selectedRunDetail,
                        ),
                        toastBanner = if (dryRun) "已发起工作流演练 (Dry-Run)" else "已触发工作流执行",
                    )
                }
            }.onFailure { err ->
                postBanner("触发工作流失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun pauseOrResumeWorkflow(id: String, pause: Boolean) {
        val cleanId = id.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val method = if (pause) "workflows.pause" else "workflows.resume"
            val res = withContext(Dispatchers.IO) { hostRequestResult(method, JSONObject().put("workflowId", cleanId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            workflows = cur.workflowsState.workflows.map { w ->
                                if (w.id == cleanId) w.copy(paused = pause, status = if (pause) "paused" else "active") else w
                            },
                        ),
                        toastBanner = if (pause) "已暂停工作流" else "已恢复工作流",
                    )
                }
            }.onFailure { err ->
                postBanner("更新工作流状态失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun loadWorkflowRuns(id: String, limit: Int = 20) {
        val cleanId = id.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("workflows.listRuns", JSONObject().put("workflowId", cleanId).put("limit", limit))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("runs") ?: JSONArray()
                val runs = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { parseWorkflowRunObj(it, cleanId) }?.let(::add)
                    }
                }
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            selectedWorkflowId = cleanId,
                            runsByWorkflowId = cur.workflowsState.runsByWorkflowId + (cleanId to runs),
                            selectedRunDetail = runs.firstOrNull() ?: cur.workflowsState.selectedRunDetail,
                        ),
                    )
                }
            }
        }
    }

    fun resumeWorkflowRunCheckpoint(runId: String, approved: Boolean, note: String = "") {
        val cleanRunId = runId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject()
                .put("runId", cleanRunId)
                .put("approved", approved)
                .put("decision", if (approved) "approve" else "reject")
            if (note.isNotBlank()) params.put("note", note.trim())
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.resumeRun", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val wfId = resp.optNullableString("workflow_id") ?: resp.optNullableString("workflowId") ?: ""
                val updatedRun = parseWorkflowRunObj(resp.optJSONObject("run") ?: resp, wfId)
                _state.update { cur ->
                    val nextMap = cur.workflowsState.runsByWorkflowId.mapValues { (_, list) ->
                        list.map { r ->
                            if (r.runId == cleanRunId) {
                                updatedRun ?: r.copy(status = if (approved) "completed" else "rejected")
                            } else r
                        }
                    }
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            runsByWorkflowId = nextMap,
                            selectedRunDetail = if (cur.workflowsState.selectedRunDetail?.runId == cleanRunId) {
                                updatedRun ?: cur.workflowsState.selectedRunDetail.copy(status = if (approved) "completed" else "rejected")
                            } else cur.workflowsState.selectedRunDetail,
                        ),
                        toastBanner = if (approved) "已批准工作流人工检查点" else "已拒绝工作流人工检查点",
                    )
                }
            }.onFailure { err ->
                postBanner("恢复检查点失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun previewSchedule(schedule: String, timezone: String = "UTC", count: Int = 5) {
        val cleanSched = schedule.trim().ifBlank { return }
        val cleanTz = timezone.trim().ifBlank { "UTC" }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject()
                .put("schedule", cleanSched)
                .put("timezone", cleanTz)
                .put("count", count.coerceIn(1, 20))
            val res = withContext(Dispatchers.IO) { hostRequestResult("workflows.previewSchedule", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("runs")
                    ?: resp.optJSONArray("next_runs")
                    ?: resp.optJSONArray("occurrences")
                    ?: JSONArray()
                val runs = buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optNonNullString(i).trim()
                        if (s.isNotEmpty()) add(s)
                    }
                }
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            schedulePreviewExpression = cleanSched,
                            schedulePreviewTimezone = cleanTz,
                            schedulePreviewRuns = runs,
                        ),
                    )
                }
            }.onFailure { err ->
                postBanner("排程预览失败：${err.message ?: "表达式无效"}")
            }
        }
    }

    fun loadCronHistory(jobId: String, limit: Int = 20) {
        val cleanId = jobId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("jobId", cleanId).put("limit", limit.coerceIn(1, 100))
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.hermesCronHistory", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("history")
                    ?: resp.optJSONArray("runs")
                    ?: resp.optJSONArray("executions")
                    ?: resp.optJSONArray("items")
                    ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val hid = o.optNullableString("id") ?: o.optNullableString("run_id") ?: "hist-$cleanId-$i"
                        add(
                            CronExecutionHistoryItem(
                                id = hid,
                                jobId = cleanId,
                                runId = o.optNullableString("run_id") ?: hid,
                                status = o.optNonNullString("status", "completed"),
                                startedAtMs = o.optLong("started_at_ms", o.optLong("created_at_ms", 0L)),
                                finishedAtMs = o.optLong("finished_at_ms", 0L).takeIf { it > 0L },
                                output = o.optNonNullString("output", o.optNonNullString("summary", "")),
                                error = o.optNullableString("error"),
                            ),
                        )
                    }
                }
                _state.update { cur ->
                    cur.copy(
                        workflowsState = cur.workflowsState.copy(
                            cronHistoryByJobId = cur.workflowsState.cronHistoryByJobId + (cleanId to items),
                        ),
                    )
                }
            }
        }
    }

    private fun parseWorkflowList(resp: JSONObject): List<FabushiWorkflowItem> {
        val arr = resp.optJSONArray("workflows") ?: resp.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { parseWorkflowObj(it) }?.let(::add)
            }
        }
    }

    private fun parseWorkflowObj(o: JSONObject, fallbackName: String = ""): FabushiWorkflowItem? {
        val id = o.optNullableString("id") ?: o.optNullableString("workflow_id") ?: return null
        val stepsArr = o.optJSONArray("steps") ?: o.optJSONObject("definition")?.optJSONArray("steps")
        val status = o.optNonNullString("status", if (o.optBoolean("paused", false)) "paused" else "active")
        return FabushiWorkflowItem(
            id = id,
            name = o.optNonNullString("name", fallbackName.ifBlank { id }),
            description = o.optNonNullString("description"),
            schedule = o.optNullableString("schedule"),
            timezone = o.optNonNullString("timezone", "UTC").ifBlank { "UTC" },
            executionMode = o.optNonNullString("execution_mode", o.optNonNullString("executionMode", "workflow")),
            enabled = o.optBoolean("enabled", true),
            paused = o.optBoolean("paused", status.equals("paused", ignoreCase = true)),
            status = status,
            stepCount = o.optInt("step_count", stepsArr?.length() ?: 0).coerceAtLeast(0),
            botId = o.optLong("bot_id", 0L).takeIf { it > 0L },
            definitionJson = (o.optJSONObject("definition") ?: o).toString(),
            lastRunStatus = o.optNonNullString("last_run_status"),
            updatedAtMs = o.optLong("updated_at_ms", 0L),
        )
    }

    private fun parseWorkflowRunObj(o: JSONObject, fallbackWfId: String): FabushiWorkflowRunItem? {
        val runId = o.optNullableString("run_id") ?: o.optNullableString("runId") ?: o.optNullableString("id") ?: return null
        val wfId = o.optNullableString("workflow_id") ?: o.optNullableString("workflowId") ?: fallbackWfId
        val stepsArr = o.optJSONArray("steps") ?: JSONArray()
        val steps = buildList {
            for (i in 0 until stepsArr.length()) {
                val s = stepsArr.optJSONObject(i) ?: continue
                add(
                    FabushiWorkflowStepTrace(
                        stepId = s.optNonNullString("step_id", s.optNonNullString("id", "step-$i")),
                        name = s.optNonNullString("name", s.optNonNullString("id", "Step ${i + 1}")),
                        kind = s.optNonNullString("kind", "step"),
                        status = s.optNonNullString("status", "pending"),
                        output = s.optNonNullString("output"),
                        error = s.optNullableString("error"),
                        durationMs = s.optLong("duration_ms", 0L).takeIf { it > 0L },
                    ),
                )
            }
        }
        return FabushiWorkflowRunItem(
            runId = runId,
            workflowId = wfId,
            status = o.optNonNullString("status", "running"),
            dryRun = o.optBoolean("dry_run", o.optBoolean("dryRun", false)),
            checkpointPrompt = o.optNullableString("checkpoint_prompt") ?: o.optNullableString("checkpointPrompt"),
            startedAtMs = o.optLong("started_at_ms", 0L),
            finishedAtMs = o.optLong("finished_at_ms", 0L).takeIf { it > 0L },
            output = o.optNonNullString("output"),
            error = o.optNullableString("error"),
            steps = steps,
        )
    }

    // ========================================================================
    // R7: Installable Offline `.fapp` MiniApp Catalog & Host
    // ========================================================================

    fun refreshFappCatalog(query: String? = null, category: String? = null) {
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(fappCatalogState = cur.fappCatalogState.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val qParams = JSONObject()
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { qParams.put("q", it) }
            category?.trim()?.takeIf { it.isNotEmpty() && !it.equals("all", ignoreCase = true) }?.let { qParams.put("category", it) }
            val (catRes, instRes) = withContext(Dispatchers.IO) {
                val c = hostRequestResult("fapp.catalogList", qParams)
                val i = if (_state.value.isAuthenticated) hostRequestResult("fapp.listInstalled") else Result.success(JSONObject())
                c to i
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val installedList = instRes.getOrNull()?.let(::parseFappInstalledList) ?: _state.value.fappCatalogState.installedApps
            val installedMap = installedList.associateBy { it.appId }
            catRes.onSuccess { resp ->
                val catalog = parseFappCatalogList(resp, installedMap)
                _state.update { cur ->
                    cur.copy(
                        fappCatalogState = cur.fappCatalogState.copy(
                            loading = false,
                            error = null,
                            catalogApps = catalog,
                            installedApps = installedList,
                            lastSyncedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        fappCatalogState = cur.fappCatalogState.copy(
                            loading = false,
                            error = err.message ?: "加载 .fapp 目录失败",
                            installedApps = installedList,
                        ),
                    )
                }
            }
        }
    }

    fun installFappPackage(appId: String, version: String) {
        val cleanId = appId.trim()
        val cleanVer = version.trim()
        if (!FabushiFappHost.isValidAppId(cleanId) || !FabushiFappHost.isValidVersion(cleanVer)) {
            postBanner("无效的 .fapp 应用 ID 或版本号")
            return
        }
        val catalogEntry = _state.value.fappCatalogState.catalogApps.firstOrNull { it.appId == cleanId }
            ?: FappCatalogEntry(appId = cleanId, name = cleanId, version = cleanVer)
        val existingInstalled = _state.value.fappCatalogState.installedApps.firstOrNull { it.appId == cleanId }
        val diff = FabushiFappPermissionDiffGate.computeDiff(
            appId = cleanId,
            appName = catalogEntry.name,
            targetVersion = cleanVer,
            previousPermissions = existingInstalled?.grantedPermissions.orEmpty(),
            requestedPermissions = catalogEntry.permissions,
        )
        if (FabushiFappPermissionDiffGate.requiresUserApproval(diff, isFreshInstall = existingInstalled == null)) {
            pendingFappInstallByAppId[cleanId] = catalogEntry to cleanVer
            _state.update { cur ->
                cur.copy(fappCatalogState = cur.fappCatalogState.copy(pendingPermissionDiff = diff))
            }
            return
        }
        executeFappInstall(catalogEntry, cleanVer, catalogEntry.permissions)
    }

    fun confirmFappPermissionDiff(appId: String, approved: Boolean) {
        val pending = _state.value.fappCatalogState.pendingPermissionDiff
        val staged = pendingFappInstallByAppId.remove(appId)
        _state.update { cur ->
            cur.copy(fappCatalogState = cur.fappCatalogState.copy(pendingPermissionDiff = null))
        }
        if (!approved) {
            postBanner("已取消 .fapp 权限授权")
            return
        }
        val entry = staged?.first ?: _state.value.fappCatalogState.catalogApps.firstOrNull { it.appId == appId } ?: return
        val version = staged?.second ?: pending?.targetVersion ?: entry.version
        val granted = pending?.requestedPermissions ?: entry.permissions
        executeFappInstall(entry, version, granted)
    }

    private fun executeFappInstall(entry: FappCatalogEntry, version: String, grantedPermissions: List<String>) {
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(fappCatalogState = cur.fappCatalogState.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val dlParams = JSONObject()
                .put("appId", entry.appId)
                .put("version", version)
            entry.sha256?.takeIf { it.isNotBlank() }?.let { dlParams.put("expectedSha256", it) }
            val dlRes = withContext(Dispatchers.IO) { hostRequestResult("fapp.downloadPackage", dlParams) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val dl = dlRes.getOrNull()
            if (dl == null) {
                val msg = dlRes.exceptionOrNull()?.message ?: "下载 .fapp 失败"
                _state.update { cur -> cur.copy(fappCatalogState = cur.fappCatalogState.copy(loading = false, error = msg)) }
                postBanner("安装 .fapp 失败：$msg")
                return@launch
            }
            val localPath = dl.optNullableString("localPath")
            val sha256 = dl.optNullableString("sha256")
            if (!localPath.isNullOrBlank()) {
                val inspect = withContext(Dispatchers.IO) {
                    FabushiFappHost.inspectFappArchive(localPath, expectedSha256 = sha256)
                }
                if (inspect.isFailure) {
                    val msg = inspect.exceptionOrNull()?.message ?: "校验 .fapp 包失败"
                    _state.update { cur -> cur.copy(fappCatalogState = cur.fappCatalogState.copy(loading = false, error = msg)) }
                    postBanner("安全校验未通过：$msg")
                    return@launch
                }
            }
            if (_state.value.isAuthenticated) {
                withContext(Dispatchers.IO) {
                    hostRequestResult(
                        "fapp.upsertInstalled",
                        JSONObject()
                            .put("app_id", entry.appId)
                            .put("name", entry.name)
                            .put("version", version)
                            .put("granted_permissions", JSONArray(grantedPermissions)),
                    )
                }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val record = FappInstalledRecord(
                appId = entry.appId,
                name = entry.name,
                version = version,
                grantedPermissions = grantedPermissions,
                localPath = localPath,
                sha256 = sha256,
                installedAtMs = System.currentTimeMillis(),
            )
            _state.update { cur ->
                cur.copy(
                    fappCatalogState = cur.fappCatalogState.copy(
                        loading = false,
                        error = null,
                        installedApps = listOf(record) + cur.fappCatalogState.installedApps.filterNot { it.appId == entry.appId },
                        catalogApps = cur.fappCatalogState.catalogApps.map {
                            if (it.appId == entry.appId) it.copy(installedVersion = version) else it
                        },
                    ),
                    toastBanner = "已安装离线小程序：${entry.name} v$version",
                )
            }
        }
    }

    fun uninstallFapp(appId: String) {
        val cleanId = appId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { hostRequestResult("fapp.uninstall", JSONObject().put("appId", cleanId)) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        fappCatalogState = cur.fappCatalogState.copy(
                            installedApps = cur.fappCatalogState.installedApps.filterNot { it.appId == cleanId },
                            catalogApps = cur.fappCatalogState.catalogApps.map {
                                if (it.appId == cleanId) it.copy(installedVersion = null) else it
                            },
                        ),
                        toastBanner = "已卸载 .fapp 小程序 ($cleanId)",
                    )
                }
            }.onFailure { err ->
                postBanner("卸载 .fapp 失败：${err.message ?: "网络异常"}")
            }
        }
    }

    fun syncFappState(appId: String) {
        val cleanId = appId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(fappCatalogState = cur.fappCatalogState.copy(syncingAppId = cleanId)) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val pushRes = hostRequestResult(
                    "fapp.syncPush",
                    JSONObject().put("appId", cleanId).put("deltas", JSONArray()),
                )
                if (pushRes.isSuccess) pushRes else hostRequestResult("fapp.syncPull", JSONObject().put("appId", cleanId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val cursor = resp.optNullableString("cursor")
                _state.update { cur ->
                    cur.copy(
                        fappCatalogState = cur.fappCatalogState.copy(
                            syncingAppId = null,
                            lastSyncStatus = "已同步 ($cleanId)",
                            installedApps = cur.fappCatalogState.installedApps.map {
                                if (it.appId == cleanId) it.copy(lastSyncCursor = cursor ?: it.lastSyncCursor) else it
                            },
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(
                        fappCatalogState = cur.fappCatalogState.copy(
                            syncingAppId = null,
                            lastSyncStatus = "同步失败：${err.message}",
                        ),
                    )
                }
            }
        }
    }

    private fun parseFappCatalogList(
        resp: JSONObject,
        installedById: Map<String, FappInstalledRecord>,
    ): List<FappCatalogEntry> {
        val arr = resp.optJSONArray("apps") ?: resp.optJSONArray("catalog") ?: resp.optJSONArray("items") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val appId = o.optNullableString("app_id") ?: o.optNullableString("appId") ?: o.optNullableString("id") ?: continue
                val perms = buildList {
                    val pArr = o.optJSONArray("permissions")
                    if (pArr != null) for (j in 0 until pArr.length()) {
                        pArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(
                    FappCatalogEntry(
                        appId = appId,
                        name = o.optNonNullString("name", o.optNonNullString("display_name", appId)),
                        version = o.optNonNullString("version", o.optNonNullString("latest_version", "1.0.0")),
                        description = o.optNonNullString("description"),
                        category = o.optNonNullString("category", "general"),
                        publisher = o.optNonNullString("publisher", o.optNonNullString("author", "Fabushi")),
                        sha256 = o.optNullableString("sha256"),
                        permissions = perms,
                        iconUrl = o.optNullableString("icon_url") ?: o.optNullableString("iconUrl"),
                        verified = o.optBoolean("verified", false),
                        installedVersion = installedById[appId]?.version,
                    ),
                )
            }
        }
    }

    private fun parseFappInstalledList(resp: JSONObject): List<FappInstalledRecord> {
        val arr = resp.optJSONArray("apps") ?: resp.optJSONArray("installed") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val appId = o.optNullableString("app_id") ?: o.optNullableString("appId") ?: o.optNullableString("id") ?: continue
                val perms = buildList {
                    val pArr = o.optJSONArray("granted_permissions") ?: o.optJSONArray("permissions")
                    if (pArr != null) for (j in 0 until pArr.length()) {
                        pArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(
                    FappInstalledRecord(
                        appId = appId,
                        name = o.optNonNullString("name", appId),
                        version = o.optNonNullString("version", "1.0.0"),
                        grantedPermissions = perms,
                        localPath = o.optNullableString("local_path") ?: o.optNullableString("localPath"),
                        sha256 = o.optNullableString("sha256"),
                        installedAtMs = o.optLong("installed_at_ms", 0L),
                        lastSyncCursor = o.optNullableString("last_sync_cursor"),
                    ),
                )
            }
        }
    }

    // ========================================================================
    // R11: Self-Hosted IM Parity Actions (Todos, Tags, Shared Media, Moderation, Inline Bots)
    // ========================================================================

    fun toggleTodoItem(chatId: String, messageId: String, itemId: String) {
        val secretBlock = agentResilienceController.isSecretChatCleartextBlocked(chatId)
        if (secretBlock != null) {
            postBanner("$secretBlock: 加密聊天禁止明文清单操作")
            return
        }
        val numChat = chatId.toLongOrNull() ?: return
        val numMsg = messageId.toLongOrNull() ?: return
        updateMessageInChat(chatId, messageId) { msg ->
            msg.copy(todoItems = msg.todoItems.map { if (it.id == itemId) it.copy(completed = !it.completed) else it })
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.todoToggle",
                    JSONObject().put("chatId", numChat).put("messageId", numMsg).put("itemId", itemId),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onFailure { err -> postBanner(formatE2eeOrNetworkError("更新待办状态失败", err)) }
        }
    }

    fun appendTodoItem(chatId: String, messageId: String, text: String) {
        val clean = text.trim().ifBlank { return }
        val secretBlock = agentResilienceController.isSecretChatCleartextBlocked(chatId)
        if (secretBlock != null) {
            postBanner("$secretBlock: 加密聊天禁止明文清单操作")
            return
        }
        val numChat = chatId.toLongOrNull() ?: return
        val numMsg = messageId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.todoAppend",
                    JSONObject().put("chatId", numChat).put("messageId", numMsg).put("text", clean),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val newId = resp.optNullableString("item_id") ?: "todo-${System.currentTimeMillis()}"
                updateMessageInChat(chatId, messageId) { msg ->
                    msg.copy(todoItems = msg.todoItems + TelegramTodoItem(id = newId, text = clean, completed = false))
                }
            }.onFailure { err -> postBanner(formatE2eeOrNetworkError("添加待办项失败", err)) }
        }
    }

    fun reportContent(targetType: String, targetId: String, reason: String, comment: String = "") {
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject()
                .put("targetType", targetType.trim().ifBlank { "message" })
                .put("targetId", targetId.trim())
                .put("reason", reason.trim().ifBlank { "other" })
                .put("comment", comment.trim())
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.reportContent", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { postBanner("举报已提交") }
                .onFailure { err -> postBanner("提交举报失败：${err.message ?: "网络异常"}") }
        }
    }

    fun loadSavedTags() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.listSavedTags") }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("tags") ?: JSONArray()
                val tags = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val tag = o.optNullableString("tag") ?: o.optNullableString("emoji") ?: continue
                        add(
                            SavedMessageTagItem(
                                tag = tag,
                                title = o.optNonNullString("title", tag),
                                count = o.optInt("count", 0).coerceAtLeast(0),
                            ),
                        )
                    }
                }
                _state.update { it.copy(savedTags = tags) }
            }
        }
    }

    fun setSavedTagFilter(tag: String?) {
        _state.update { it.copy(activeSavedTagFilter = tag?.trim()?.takeIf { t -> t.isNotEmpty() }) }
    }

    fun addSavedTag(chatId: String, messageId: String, tag: String, title: String = "") {
        val cleanTag = tag.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject()
                .put("tag", cleanTag)
                .put("title", title.trim().ifBlank { cleanTag })
            chatId.toLongOrNull()?.let { params.put("chatId", it) }
            messageId.toLongOrNull()?.let { params.put("messageId", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.addSavedTag", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    val next = (cur.savedTags.filterNot { it.tag == cleanTag }) +
                        SavedMessageTagItem(tag = cleanTag, title = title.trim().ifBlank { cleanTag }, count = 1)
                    cur.copy(savedTags = next, toastBanner = "已添加收藏标签：$cleanTag")
                }
            }.onFailure { err -> postBanner("添加标签失败：${err.message ?: "网络异常"}") }
        }
    }

    fun deleteSavedTag(tag: String) {
        val cleanTag = tag.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.deleteSavedTag", JSONObject().put("tag", cleanTag))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        savedTags = cur.savedTags.filterNot { it.tag == cleanTag },
                        activeSavedTagFilter = cur.activeSavedTagFilter?.takeUnless { it == cleanTag },
                        toastBanner = "已删除收藏标签：$cleanTag",
                    )
                }
            }
        }
    }

    fun loadSharedMedia(chatId: String, mediaType: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val cleanType = mediaType.trim().lowercase(Locale.ROOT).ifBlank { "photo" }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("chatId", numChat).put("mediaType", cleanType)
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.listSharedMedia", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("items") ?: resp.optJSONArray("messages") ?: JSONArray()
                val myUid = currentServerUserId
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { parseServerMessageJson(it, chatId, myUid, 0L) }?.let(::add)
                    }
                }
                _state.update { cur ->
                    cur.copy(sharedMediaByChatAndType = cur.sharedMediaByChatAndType + ("$chatId:$cleanType" to items))
                }
            }
        }
    }

    fun loadPollVoters(pollId: String, optionId: Int? = null) {
        val cleanPoll = pollId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("pollId", cleanPoll)
            optionId?.let { params.put("optionId", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.listPollVoters", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("voters") ?: resp.optJSONArray("users") ?: JSONArray()
                val voters = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val uid = o.optLong("user_id", 0L).takeIf { it > 0L }?.toString()
                            ?: o.optNullableString("user_id")
                            ?: o.optNullableString("id")
                            ?: continue
                        add(
                            PollVoterItem(
                                userId = uid,
                                displayName = o.optNonNullString("display_name", o.optNonNullString("username", "User #$uid")),
                                username = o.optNonNullString("username"),
                                optionId = o.optInt("option_id", optionId ?: 0),
                            ),
                        )
                    }
                }
                _state.update { cur -> cur.copy(pollVotersByPollId = cur.pollVotersByPollId + (cleanPoll to voters)) }
            }
        }
    }

    fun loadChannelComments(chatId: String, messageId: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val numMsg = messageId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.listChannelComments",
                    JSONObject().put("chatId", numChat).put("messageId", numMsg),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("comments") ?: resp.optJSONArray("messages") ?: JSONArray()
                val myUid = currentServerUserId
                val comments = buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { parseServerMessageJson(it, chatId, myUid, 0L) }?.let(::add)
                    }
                }
                _state.update { cur ->
                    cur.copy(discussionCommentsByMessage = cur.discussionCommentsByMessage + (messageId to comments))
                }
            }
        }
    }

    fun loadJoinRequests(chatId: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listJoinRequests", JSONObject().put("chatId", numChat))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("requests") ?: JSONArray()
                val reqs = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val uid = o.optLong("user_id", 0L).takeIf { it > 0L }?.toString()
                            ?: o.optNullableString("user_id")
                            ?: continue
                        add(
                            ChatJoinRequestItem(
                                userId = uid,
                                chatId = chatId,
                                displayName = o.optNonNullString("display_name", o.optNonNullString("username", "User #$uid")),
                                username = o.optNonNullString("username"),
                                bio = o.optNonNullString("bio"),
                                status = o.optNonNullString("status", "pending"),
                                requestedAtMs = o.optLong("requested_at_ms", 0L),
                            ),
                        )
                    }
                }
                _state.update { cur ->
                    cur.copy(
                        joinRequestsByChat = cur.joinRequestsByChat + (chatId to reqs),
                        chats = cur.chats.map { c ->
                            if (c.id == chatId) c.copy(pendingJoinRequestsCount = reqs.count { it.status == "pending" }) else c
                        },
                    )
                }
            }
        }
    }

    fun decideJoinRequest(chatId: String, userId: String, approve: Boolean) {
        val numChat = chatId.toLongOrNull() ?: return
        val numUser = userId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val method = if (approve) "telegram.server.approveJoinRequest" else "telegram.server.declineJoinRequest"
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(method, JSONObject().put("chatId", numChat).put("userId", numUser))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    val remaining = cur.joinRequestsByChat[chatId].orEmpty().filterNot { it.userId == userId }
                    cur.copy(
                        joinRequestsByChat = cur.joinRequestsByChat + (chatId to remaining),
                        chats = cur.chats.map { c ->
                            if (c.id == chatId) c.copy(pendingJoinRequestsCount = remaining.count { it.status == "pending" }) else c
                        },
                        toastBanner = if (approve) "已批准入群申请" else "已拒绝入群申请",
                    )
                }
            }.onFailure { err -> postBanner("处理入群申请失败：${err.message ?: "网络异常"}") }
        }
    }

    fun updateChatPermissions(chatId: String, permissionsJson: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val perms = runCatching { JSONObject(permissionsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.updateChatPermissions",
                    JSONObject().put("chatId", numChat).put("permissions", perms),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { postBanner("已更新群组默认权限") }
                .onFailure { err -> postBanner("更新权限失败：${err.message ?: "网络异常"}") }
        }
    }

    fun restrictChatMember(chatId: String, userId: String, bannedRightsJson: String, untilDateMs: Long? = null) {
        val numChat = chatId.toLongOrNull() ?: return
        val numUser = userId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val rights = runCatching { JSONObject(bannedRightsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            val params = JSONObject()
                .put("chatId", numChat)
                .put("userId", numUser)
                .put("bannedRights", rights)
            untilDateMs?.let { params.put("untilDateMs", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.restrictChatMember", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { postBanner("已更新成员限制权限") }
                .onFailure { err -> postBanner("限制成员失败：${err.message ?: "网络异常"}") }
        }
    }

    fun transferChatOwnership(chatId: String, newOwnerId: String, password: String? = null) {
        val numChat = chatId.toLongOrNull() ?: return
        val numOwner = newOwnerId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("chatId", numChat).put("newOwnerId", numOwner)
            password?.takeIf { it.isNotBlank() }?.let { params.put("password", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.transferChatOwnership", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { postBanner("已转让群组/频道所有权") }
                .onFailure { err -> postBanner("转让所有权失败：${err.message ?: "网络异常"}") }
        }
    }

    fun loadAdminLog(chatId: String, query: String? = null) {
        val numChat = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("chatId", numChat)
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("q", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.listAdminLog", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("entries") ?: resp.optJSONArray("events") ?: JSONArray()
                val entries = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            ChatAdminLogEntry(
                                id = o.optNonNullString("id", "al-$i"),
                                chatId = chatId,
                                actorName = o.optNonNullString("actor_name", o.optNonNullString("actorName", "Admin")),
                                action = o.optNonNullString("action", "event"),
                                detail = o.optNonNullString("detail", o.optNonNullString("summary", "")),
                                createdAtMs = o.optLong("created_at_ms", 0L),
                            ),
                        )
                    }
                }
                _state.update { cur -> cur.copy(adminLogByChat = cur.adminLogByChat + (chatId to entries)) }
            }
        }
    }

    fun loadChatBoosts(chatId: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.listBoosts", JSONObject().put("chatId", numChat))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val summary = ChatBoostSummary(
                    chatId = chatId,
                    boostCount = resp.optInt("boost_count", resp.optInt("boostCount", 0)).coerceAtLeast(0),
                    level = resp.optInt("level", 0).coerceAtLeast(0),
                    nextLevelBoosts = resp.optInt("next_level_boosts", resp.optInt("nextLevelBoosts", 1)).coerceAtLeast(1),
                    myBoosts = resp.optInt("my_boosts", resp.optInt("myBoosts", 0)).coerceAtLeast(0),
                )
                _state.update { cur -> cur.copy(chatBoostsByChat = cur.chatBoostsByChat + (chatId to summary)) }
            }
        }
    }

    fun boostChat(chatId: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.createBoost", JSONObject().put("chatId", numChat))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val prev = _state.value.chatBoostsByChat[chatId] ?: ChatBoostSummary(chatId = chatId)
                val summary = ChatBoostSummary(
                    chatId = chatId,
                    boostCount = resp.optInt("boost_count", prev.boostCount + 1).coerceAtLeast(0),
                    level = resp.optInt("level", prev.level).coerceAtLeast(0),
                    nextLevelBoosts = resp.optInt("next_level_boosts", prev.nextLevelBoosts).coerceAtLeast(1),
                    myBoosts = resp.optInt("my_boosts", prev.myBoosts + 1).coerceAtLeast(0),
                )
                _state.update { cur ->
                    cur.copy(
                        chatBoostsByChat = cur.chatBoostsByChat + (chatId to summary),
                        toastBanner = "已助力当前频道/群组 (Boost +1)",
                    )
                }
            }.onFailure { err -> postBanner("助力失败：${err.message ?: "网络异常"}") }
        }
    }

    fun replyToStory(storyId: String, text: String) {
        val cleanText = text.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.replyStory",
                    JSONObject().put("storyId", storyId).put("text", cleanText),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { postBanner("已回复动态") }
                .onFailure { err -> postBanner("回复动态失败：${err.message ?: "网络异常"}") }
        }
    }

    fun fetchWebpagePreview(url: String, onResult: (TelegramWebPagePreview?) -> Unit = {}) {
        val cleanUrl = url.trim()
        if (!isSafeInChatBrowserUrl(cleanUrl)) {
            onResult(null)
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("telegram.server.fetchWebpagePreview", JSONObject().put("url", cleanUrl))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val parsed = res.getOrNull()?.let { resp ->
                parseWebPagePreview(resp.optJSONObject("preview") ?: resp.optJSONObject("webpage") ?: resp)
            }
            onResult(parsed)
        }
    }

    fun sendBotCallback(chatId: String, messageId: String, callbackData: String) {
        val numChat = chatId.toLongOrNull() ?: return
        val numMsg = messageId.toLongOrNull() ?: return
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "telegram.server.sendChatCallback",
                    JSONObject()
                        .put("chatId", numChat)
                        .put("messageId", numMsg)
                        .put("callbackData", callbackData),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val text = resp.optNullableString("text") ?: resp.optNullableString("toast")
                val showAlert = resp.optBoolean("show_alert", false)
                if (showAlert && !text.isNullOrBlank()) {
                    _state.update { it.copy(activeCallbackAlert = "提示" to text) }
                } else if (!text.isNullOrBlank()) {
                    postBanner(text)
                }
            }.onFailure { err -> postBanner("Bot 回调失败：${err.message ?: "网络异常"}") }
        }
    }

    fun queryBotInline(botUsername: String, query: String, chatId: String) {
        val cleanBot = botUsername.trim().trimStart('@').ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject()
                .put("botUsername", cleanBot)
                .put("query", query)
            chatId.toLongOrNull()?.let { params.put("chatId", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("telegram.server.queryBotInline", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("results") ?: JSONArray()
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optNullableString("id") ?: "inl-$i"
                        val title = o.optNonNullString("title", id)
                        add(
                            BotInlineResultItem(
                                id = id,
                                botUsername = cleanBot,
                                title = title,
                                description = o.optNonNullString("description"),
                                sendText = o.optNonNullString("send_text", o.optNonNullString("sendText", title)),
                                thumbUrl = o.optNullableString("thumb_url") ?: o.optNullableString("thumbUrl"),
                                resultType = o.optNonNullString("type", "article"),
                            ),
                        )
                    }
                }
                _state.update { it.copy(activeInlineBotResults = items) }
            }
        }
    }

    fun clearInlineBotResults() {
        _state.update { it.copy(activeInlineBotResults = emptyList()) }
    }

    // ========================================================================
    // R12 & R14: OpenCode Integrations, Credentials, Sessions & Chrome Extension PKCE Sign-In
    // ========================================================================

    fun refreshIntegrations() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(integrationsState = cur.integrationsState.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val (intRes, credRes) = withContext(Dispatchers.IO) {
                Pair(
                    hostRequestResult("integrations.list"),
                    hostRequestResult("integrations.listCredentials"),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            val integrations = intRes.getOrNull()?.let(::parseIntegrationsList) ?: _state.value.integrationsState.integrations
            val credentials = credRes.getOrNull()?.let(::parseCredentialsList) ?: _state.value.integrationsState.credentials
            val err = intRes.exceptionOrNull()?.message ?: credRes.exceptionOrNull()?.message
            _state.update { cur ->
                cur.copy(
                    integrationsState = cur.integrationsState.copy(
                        loading = false,
                        error = err,
                        integrations = integrations,
                        credentials = credentials,
                        lastSyncedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun connectIntegrationApiKey(integrationId: String, apiKey: String, baseUrl: String? = null) {
        val cleanId = integrationId.trim().ifBlank { return }
        val cleanKey = apiKey.trim().ifBlank {
            postBanner("请输入有效 API Key")
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("integrationId", cleanId).put("apiKey", cleanKey)
            baseUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("baseUrl", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("integrations.connectKey", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                postBanner("已连接集成：$cleanId")
                refreshIntegrations()
            }.onFailure { err -> postBanner("连接集成失败：${err.message ?: "网络异常"}") }
        }
    }

    fun activateCredential(credentialId: String) {
        val cleanId = credentialId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("integrations.activateCredential", JSONObject().put("credentialId", cleanId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                postBanner("已切换激活凭据")
                refreshIntegrations()
            }.onFailure { err -> postBanner("激活凭据失败：${err.message ?: "网络异常"}") }
        }
    }

    fun deleteCredential(credentialId: String) {
        val cleanId = credentialId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult("integrations.deleteCredential", JSONObject().put("credentialId", cleanId))
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        integrationsState = cur.integrationsState.copy(
                            credentials = cur.integrationsState.credentials.filterNot { it.id == cleanId },
                        ),
                        toastBanner = "已删除凭据",
                    )
                }
            }.onFailure { err -> postBanner("删除凭据失败：${err.message ?: "网络异常"}") }
        }
    }

    fun forkAgentSession(sessionId: String) = invokeAgentSessionControl("sessions.fork", sessionId, "已分叉智能体会话")
    fun diffAgentSession(sessionId: String) = invokeAgentSessionControl("sessions.diff", sessionId, "已获取会话变更差异")
    fun revertAgentSession(sessionId: String) = invokeAgentSessionControl("sessions.revert", sessionId, "已回滚会话变更")
    fun unrevertAgentSession(sessionId: String) = invokeAgentSessionControl("sessions.unrevert", sessionId, "已撤销回滚")
    fun shareAgentSession(sessionId: String) = invokeAgentSessionControl("sessions.share", sessionId, "已生成会话分享链接")

    fun setAgentSessionMode(sessionId: String, mode: String) = invokeAgentSessionControl(
        method = "sessions.setMode",
        sessionId = sessionId,
        successMsg = "已切换会话模式：$mode",
        extra = JSONObject().put("mode", mode.trim()),
    )

    fun setAgentSessionGoal(sessionId: String, goal: String) = invokeAgentSessionControl(
        method = "sessions.goal",
        sessionId = sessionId,
        successMsg = "已更新会话目标",
        extra = JSONObject().put("goal", goal.trim()),
    )

    private fun invokeAgentSessionControl(
        method: String,
        sessionId: String,
        successMsg: String,
        extra: JSONObject = JSONObject(),
    ) {
        val cleanId = sessionId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject(extra.toString()).put("sessionId", cleanId)
            val res = withContext(Dispatchers.IO) { hostRequestResult(method, params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val shareUrl = resp.optNullableString("url") ?: resp.optNullableString("share_url")
                _state.update { cur ->
                    cur.copy(
                        integrationsState = cur.integrationsState.copy(
                            lastSessionOpOutput = resp.toString().take(2000),
                            lastSessionShareUrl = shareUrl ?: cur.integrationsState.lastSessionShareUrl,
                        ),
                        toastBanner = successMsg,
                    )
                }
            }.onFailure { err -> postBanner("会话操作失败：${err.message ?: "网络异常"}") }
        }
    }

    fun refreshExtensionSignInRequests() {
        if (!_state.value.isAuthenticated) return
        val capturedGen = generationFence.currentGeneration
        _state.update { cur -> cur.copy(extensionSignInState = cur.extensionSignInState.copy(loading = true, error = null)) }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { hostRequestResult("extSignIn.listRequests") }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess { resp ->
                val arr = resp.optJSONArray("requests") ?: JSONArray()
                val reqs = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val rid = o.optNullableString("id") ?: o.optNullableString("request_id") ?: continue
                        val choicesArr = o.optJSONArray("choices") ?: JSONArray()
                        val choices = buildList {
                            for (j in 0 until choicesArr.length()) {
                                val n = choicesArr.optInt(j, -1)
                                if (n in 0..99) add(n)
                            }
                        }
                        add(
                            ExtensionSignInRequestItem(
                                requestId = rid,
                                choices = choices,
                                platform = o.optNonNullString("platform", "Chrome Extension"),
                                browserLabel = o.optNonNullString("browser", o.optNonNullString("user_agent", "")),
                                createdAt = o.optNonNullString("created_at"),
                                expiresAt = o.optNonNullString("expires_at"),
                            ),
                        )
                    }
                }
                _state.update { cur ->
                    cur.copy(
                        extensionSignInState = cur.extensionSignInState.copy(
                            loading = false,
                            error = null,
                            requests = reqs,
                            snoozedUntil = resp.optNullableString("snoozed_until"),
                        ),
                    )
                }
            }.onFailure { err ->
                _state.update { cur ->
                    cur.copy(extensionSignInState = cur.extensionSignInState.copy(loading = false, error = err.message))
                }
            }
        }
    }

    fun answerExtensionSignIn(requestId: String, chosenNumber: Int) {
        val cleanId = requestId.trim().ifBlank { return }
        if (chosenNumber !in 0..99) {
            postBanner("请选择 0-99 之间的有效核验数字")
            return
        }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                hostRequestResult(
                    "extSignIn.answer",
                    JSONObject().put("requestId", cleanId).put("number", chosenNumber),
                )
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        extensionSignInState = cur.extensionSignInState.copy(
                            requests = cur.extensionSignInState.requests.filterNot { it.requestId == cleanId },
                            lastMessage = "已确认浏览器扩展登录 ($chosenNumber)",
                        ),
                        toastBanner = "已确认浏览器扩展登录",
                    )
                }
            }.onFailure { err -> postBanner("确认扩展登录失败：${err.message ?: "数字不匹配或已过期"}") }
        }
    }

    fun denyExtensionSignIn(requestId: String, snooze: String? = null) {
        val cleanId = requestId.trim().ifBlank { return }
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val params = JSONObject().put("requestId", cleanId)
            snooze?.trim()?.takeIf { it.isNotEmpty() }?.let { params.put("snooze", it) }
            val res = withContext(Dispatchers.IO) { hostRequestResult("extSignIn.deny", params) }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        extensionSignInState = cur.extensionSignInState.copy(
                            requests = cur.extensionSignInState.requests.filterNot { it.requestId == cleanId },
                            lastMessage = if (!snooze.isNullOrBlank()) "已拒绝并静默提示 ($snooze)" else "已拒绝浏览器扩展登录请求",
                        ),
                        toastBanner = "已拒绝浏览器扩展登录请求",
                    )
                }
            }.onFailure { err -> postBanner("拒绝扩展登录失败：${err.message ?: "网络异常"}") }
        }
    }

    fun clearExtensionSignInSnooze() {
        val capturedGen = generationFence.currentGeneration
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) { hostRequestResult("extSignIn.clearSnooze") }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            res.onSuccess {
                _state.update { cur ->
                    cur.copy(
                        extensionSignInState = cur.extensionSignInState.copy(snoozedUntil = null, lastMessage = "已解除扩展登录静默"),
                        toastBanner = "已解除浏览器扩展登录静默",
                    )
                }
            }
        }
    }

    private fun parseIntegrationsList(resp: JSONObject): List<IntegrationProviderItem> {
        val arr = resp.optJSONArray("integrations") ?: resp.optJSONArray("providers") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNullableString("id") ?: o.optNullableString("slug") ?: continue
                val methods = buildList {
                    val mArr = o.optJSONArray("auth_methods") ?: o.optJSONArray("authMethods")
                    if (mArr != null) for (j in 0 until mArr.length()) {
                        mArr.optNonNullString(j).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                add(
                    IntegrationProviderItem(
                        id = id,
                        name = o.optNonNullString("name", id),
                        description = o.optNonNullString("description"),
                        category = o.optNonNullString("category", "provider"),
                        authMethods = methods,
                        connected = o.optBoolean("connected", o.optNonNullString("status").equals("connected", ignoreCase = true)),
                        status = o.optNonNullString("status", if (o.optBoolean("connected", false)) "connected" else "disconnected"),
                        defaultBaseUrl = o.optNullableString("default_base_url") ?: o.optNullableString("base_url"),
                    ),
                )
            }
        }
    }

    private fun parseCredentialsList(resp: JSONObject): List<IntegrationCredentialItem> {
        val arr = resp.optJSONArray("credentials") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNullableString("id") ?: o.optNullableString("credential_id") ?: continue
                add(
                    IntegrationCredentialItem(
                        id = id,
                        integrationId = o.optNonNullString("integration_id", o.optNonNullString("provider_id", "")),
                        label = o.optNonNullString("label", o.optNonNullString("name", id)),
                        authMethod = o.optNonNullString("auth_method", "key"),
                        active = o.optBoolean("active", false),
                        maskedHint = o.optNonNullString("masked_hint", o.optNonNullString("hint", "")),
                        createdAt = o.optNonNullString("created_at"),
                    ),
                )
            }
        }
    }

    // ------------------------------------------------------------------------
    // Parsers for Desktop v2.1.18 Live Server Payloads
    // ------------------------------------------------------------------------

    private fun parseMarketplaceApps(resp: JSONObject): List<MarketplaceAppItem> {
        val arr = resp.optJSONArray("apps") ?: resp.optJSONArray("connectors") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val appId = o.optNonNullString("app_id").ifBlank { o.optNonNullString("appId").ifBlank { o.optNonNullString("id") } }
                if (appId.isBlank()) continue
                val promptsArr = o.optJSONArray("prompts")
                val prompts = buildList {
                    if (promptsArr != null) {
                        for (j in 0 until promptsArr.length()) {
                            val p = promptsArr.optJSONObject(j)
                            if (p != null) {
                                val text = p.optNonNullString("text").ifBlank { p.optNonNullString("prompt") }
                                if (text.isNotBlank()) {
                                    add(
                                        MarketplacePromptItem(
                                            id = p.optNonNullString("id", "p-$j"),
                                            text = text,
                                            zhText = p.optNullableString("zh_text") ?: p.optNullableString("zhText"),
                                        ),
                                    )
                                }
                            } else {
                                val raw = promptsArr.optNonNullString(j).trim()
                                if (raw.isNotBlank()) add(MarketplacePromptItem("p-$j", raw))
                            }
                        }
                    }
                }
                add(
                    MarketplaceAppItem(
                        appId = appId,
                        slug = o.optNonNullString("slug", appId.substringAfter(':')),
                        kind = o.optNonNullString("kind", "connector"),
                        name = o.optNonNullString("name", appId),
                        tagline = o.optNonNullString("tagline"),
                        zhTagline = o.optNullableString("zh_tagline") ?: o.optNullableString("zhTagline"),
                        description = o.optNonNullString("description"),
                        zhDescription = o.optNullableString("zh_description") ?: o.optNullableString("zhDescription"),
                        category = o.optNonNullString("category", "General"),
                        creatorName = o.optNonNullString("creator_name", o.optNonNullString("creatorName", "Fabushi")),
                        version = o.optNonNullString("version", "1.0.0"),
                        brandHex = o.optNonNullString("brand_hex", o.optNonNullString("brandHex", "#126FD4")),
                        transport = o.optNonNullString("transport", "http"),
                        url = o.optNullableString("url") ?: o.optNullableString("endpoint"),
                        authKind = o.optNonNullString("auth_kind", o.optNonNullString("authKind", "open")),
                        authLabel = o.optNullableString("auth_label") ?: o.optNullableString("authLabel"),
                        authNote = o.optNullableString("auth_note") ?: o.optNullableString("authNote"),
                        verified = o.optBoolean("verified", false),
                        installCount = o.optLong("install_count", o.optLong("installCount", 0L)),
                        prompts = prompts,
                    ),
                )
            }
        }
    }

    private fun parseMarketplaceAgents(resp: JSONObject): List<MarketplaceAgentItem> {
        val arr = resp.optJSONArray("agents") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val slug = o.optNonNullString("slug").ifBlank { o.optNonNullString("id") }
                if (slug.isBlank()) continue
                val skillsArr = o.optJSONArray("skills")
                val skills = buildList {
                    if (skillsArr != null) {
                        for (j in 0 until skillsArr.length()) {
                            val s = skillsArr.optNonNullString(j).trim()
                            if (s.isNotBlank()) add(s)
                        }
                    }
                }
                add(
                    MarketplaceAgentItem(
                        slug = slug,
                        name = o.optNonNullString("name", slug),
                        title = o.optNonNullString("title"),
                        description = o.optNonNullString("description"),
                        category = o.optNonNullString("category", "General"),
                        creatorName = o.optNonNullString("creator_name", o.optNonNullString("creatorName", "Fabushi")),
                        avatarHue = o.optInt("avatar_hue", o.optInt("avatarHue", 210)),
                        skills = skills,
                        verified = o.optBoolean("verified", false),
                        featured = o.optBoolean("featured", false),
                        installCount = o.optLong("install_count", o.optLong("installCount", 0L)),
                    ),
                )
            }
        }
    }

    private fun parseMarketplaceSkills(resp: JSONObject): List<MarketplaceSkillItem> {
        val arr = resp.optJSONArray("skills") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val slug = o.optNonNullString("slug").ifBlank { o.optNonNullString("id") }
                if (slug.isBlank()) continue
                add(
                    MarketplaceSkillItem(
                        slug = slug,
                        name = o.optNonNullString("name", slug),
                        description = o.optNonNullString("description"),
                        category = o.optNonNullString("category", "General"),
                        creatorName = o.optNonNullString("creator_name", o.optNonNullString("creatorName", "Fabushi")),
                        source = o.optNonNullString("source", "official"),
                        verified = o.optBoolean("verified", false),
                        featured = o.optBoolean("featured", false),
                        installCount = o.optLong("install_count", o.optLong("installCount", 0L)),
                        skillMd = o.optNonNullString("skill_md", o.optNonNullString("skillMd")),
                    ),
                )
            }
        }
    }

    private fun parseMarketplaceConnections(resp: JSONObject): List<MarketplaceConnectionItem> {
        val arr = resp.optJSONArray("connections") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val item = parseMarketplaceConnectionObj(o)
                if (item.appId.isNotBlank()) add(item)
            }
        }
    }

    private fun parseMarketplaceConnectionObj(
        o: JSONObject,
        fallbackAppId: String = "",
        fallbackName: String = "",
    ): MarketplaceConnectionItem {
        val appId = o.optNonNullString("app_id").ifBlank { o.optNonNullString("appId", fallbackAppId) }
        val tools = parseMarketplaceTools(o.optJSONArray("discovered_tools") ?: o.optJSONArray("discoveredTools") ?: o.optJSONArray("tools"))
        return MarketplaceConnectionItem(
            appId = appId,
            kind = o.optNonNullString("kind", "connector"),
            name = o.optNonNullString("name", fallbackName).ifBlank { appId },
            status = o.optNonNullString("status", "connected"),
            accountLabel = o.optNullableString("account_label") ?: o.optNullableString("accountLabel"),
            endpoint = o.optNullableString("endpoint") ?: o.optNullableString("url"),
            transport = o.optNonNullString("transport", "http"),
            discoveredTools = tools,
            lastError = o.optNullableString("last_error") ?: o.optNullableString("lastError"),
        )
    }

    private fun parseMarketplaceTools(arr: JSONArray?): List<MarketplaceToolSchema> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i)
                if (o != null) {
                    val n = o.optNonNullString("name")
                    if (n.isNotBlank()) add(MarketplaceToolSchema(n, o.optNonNullString("description")))
                } else {
                    val n = arr.optNonNullString(i).trim()
                    if (n.isNotBlank()) add(MarketplaceToolSchema(n))
                }
            }
        }
    }

    private fun parseFabushiBotObj(o: JSONObject): FabushiBotItem? {
        val id = o.optLong("bot_user_id", o.optLong("id", 0L))
        if (id <= 0L) return null
        val username = o.optNonNullString("username").trimStart('@')
        val name = o.optNonNullString("display_name", o.optNonNullString("name", username.ifBlank { "Bot #$id" }))
        return FabushiBotItem(
            botUserId = id,
            agentId = o.optNonNullString("agent_id", o.optNonNullString("persona_id")),
            username = username,
            displayName = name,
            description = o.optNonNullString("description"),
            title = o.optNonNullString("title", name),
            executionState = o.optNonNullString("execution_state", "idle"),
            avatarShape = o.optNonNullString("avatar_shape", "circle"),
            avatarColor = o.optNonNullString("avatar_color", o.optNonNullString("avatar_hue", "#007AFF")),
            preferredModel = o.optNonNullString("preferred_model", "default"),
            thinkingLevel = o.optNonNullString("thinking_level"),
            approvalMode = o.optNonNullString("approval_mode", "ask"),
            toolsetPreset = o.optNonNullString("toolset_preset"),
            companionChatId = o.optLong("companion_chat_id").takeIf { it > 0L },
            boundNodeId = o.optNonNullString("bound_node_id").ifBlank { null },
            memoryEntriesCount = o.optInt("memory_entries_count", 0),
            skillsCount = o.optInt("skills_count", 0),
        )
    }

    private fun parseUsageDaily(arr: JSONArray?): List<UsageDailyPoint> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val date = o.optNonNullString("date", o.optNonNullString("day"))
                if (date.isBlank()) continue
                add(
                    UsageDailyPoint(
                        date = date,
                        processedTokens = o.optLong("processed_tokens", o.optLong("tokens", 0L)),
                        cachedInput = o.optLong("cached_input", 0L),
                        estimatedCostUsd = o.optDouble("estimated_cost_usd", o.optDouble("cost_usd", 0.0))
                            .takeIf { !it.isNaN() } ?: 0.0,
                        sessions = o.optInt("sessions", 0),
                    ),
                )
            }
        }
    }

    private fun parseUsageProviders(arr: JSONArray?): List<UsageProviderSummary> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val provider = o.optNonNullString("provider", o.optNonNullString("name"))
                if (provider.isBlank()) continue
                add(
                    UsageProviderSummary(
                        provider = provider,
                        tokens = o.optLong("tokens", o.optLong("processed_tokens", 0L)),
                        costUsd = o.optDouble("cost_usd", o.optDouble("estimated_cost_usd", 0.0))
                            .takeIf { !it.isNaN() } ?: 0.0,
                        requests = o.optLong("requests", o.optLong("calls", 0L)),
                    ),
                )
            }
        }
    }

    private fun parseWalletTransactions(arr: JSONArray?): List<WalletTxItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNonNullString("id", "tx-$i")
                val ts = o.optLong("created_at_ms", o.optLong("timestamp_ms", 0L))
                add(
                    WalletTxItem(
                        id = id,
                        title = o.optNonNullString("title", o.optNonNullString("description", "交易 #$id")),
                        kind = o.optNonNullString("kind", "stars"),
                        amount = o.optLong("amount", 0L),
                        timeLabel = if (ts > 0L) nowTimeLabel(ts) else o.optNonNullString("created_at"),
                    ),
                )
            }
        }
    }

    private fun parseServerRoutines(resp: JSONObject): List<RoutineCronItem> {
        val arr = resp.optJSONArray("jobs") ?: resp.optJSONArray("routines") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNonNullString("id").ifBlank { o.optNonNullString("job_id") }
                if (id.isBlank()) continue
                val prompt = o.optNonNullString("prompt")
                add(
                    RoutineCronItem(
                        id = id,
                        name = o.optNonNullString("name", o.optNonNullString("title", prompt.take(32))),
                        schedule = o.optNonNullString("schedule", o.optNonNullString("schedule_expr", "0 9 * * *")),
                        prompt = prompt,
                        enabled = o.optBoolean("enabled", true),
                        lastRunStatus = o.optNonNullString("last_run_status"),
                        botId = o.optLong("bot_id", 0L).takeIf { it > 0L },
                        timezone = o.optNonNullString("timezone", "UTC").ifBlank { "UTC" },
                        executionMode = o.optNonNullString("execution_mode", o.optNonNullString("executionMode", "agent")),
                        scriptProgram = o.optNullableString("script_program") ?: o.optNullableString("scriptProgram"),
                        scriptArgsJson = o.optNullableString("script_args_json") ?: o.optJSONArray("script_args")?.toString(),
                        scriptCwd = o.optNullableString("script_cwd") ?: o.optNullableString("scriptCwd"),
                        inlineScript = o.optNullableString("inline_script") ?: o.optNullableString("inlineScript"),
                        interpreter = o.optNullableString("interpreter"),
                        workflowJson = o.optNullableString("workflow_json") ?: o.optJSONObject("workflow")?.toString(),
                        lastRunMs = o.optLong("last_run_ms", 0L).takeIf { it > 0L },
                        nextRunMs = o.optLong("next_run_ms", 0L).takeIf { it > 0L },
                    ),
                )
            }
        }
    }

    private fun parseServerApprovals(resp: JSONObject): List<PendingServerApprovalItem> {
        val arr = resp.optJSONArray("approvals") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNonNullString("id").ifBlank { o.optNonNullString("approval_id") }
                if (id.isBlank()) continue
                add(
                    PendingServerApprovalItem(
                        id = id,
                        toolName = o.optNonNullString("tool_name", o.optNonNullString("toolName", "tool")),
                        summary = o.optNonNullString("summary", o.optNonNullString("command_summary")),
                        riskTier = o.optNonNullString("risk_tier", o.optNonNullString("risk_level", "R3")),
                        status = o.optNonNullString("status", "pending"),
                    ),
                )
            }
        }
    }

    private fun parseServerBackgroundTasks(resp: JSONObject): List<BackgroundTaskItem> {
        val arr = resp.optJSONArray("tasks") ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optNonNullString("id").ifBlank { o.optNonNullString("task_id") }
                if (id.isBlank()) continue
                val stRaw = o.optNonNullString("status", "running").lowercase()
                val status = when (stRaw) {
                    "sleeping", "active_sleep" -> BackgroundTaskStatus.SLEEPING
                    "waiting", "pending", "awaiting_approval" -> BackgroundTaskStatus.WAITING
                    "anomaly", "anomaly_detected" -> BackgroundTaskStatus.ANOMALY_DETECTED
                    "completed", "done" -> BackgroundTaskStatus.COMPLETED
                    "failed", "error", "cancelled" -> BackgroundTaskStatus.FAILED
                    else -> BackgroundTaskStatus.RUNNING
                }
                add(
                    BackgroundTaskItem(
                        id = id,
                        chatId = o.optLong("chat_id", 0L).takeIf { it > 0L }?.toString(),
                        title = o.optNonNullString("title", o.optNonNullString("prompt", "Task #$id")),
                        kind = BackgroundTaskKind.SERVER_TASK,
                        status = status,
                        detail = o.optNonNullString("detail", stRaw),
                        progressPercent = o.optInt("progress_percent", 0).coerceIn(0, 100),
                        outputPreview = o.optNonNullString("output_preview"),
                    ),
                )
            }
        }
    }

    override fun onCleared() {
        generationFence.advance()
        phase2DeferredJob?.cancel()
        phase2DeferredJob = null
        prefetchTopChatsJob?.cancel()
        prefetchTopChatsJob = null
        wsHeartbeatJob?.cancel()
        wsHeartbeatJob = null
        wsFallbackPollJob?.cancel()
        wsFallbackPollJob = null
        marketplaceOAuthPollJob?.cancel()
        disconnectServerWebSocket()
        typingTimeoutJobs.values.forEach { it.cancel() }
        typingTimeoutJobs.clear()
        mikaEventsJob?.cancel()
        callTimerJob?.cancel()
        agentResilienceController.onAccountReset()
        mediaVoiceController.close()
        billingCommunityController.onAccountReset()
        runCatching { wsHttpClient.dispatcher.executorService.shutdown() }
        runCatching { wsHttpClient.connectionPool.evictAll() }
        runCatching { mahayanaHost?.close() }
        super.onCleared()
    }

    /**
     * Zero-fake-data initial state: contains strictly static composer picker palettes
     * (slash hints, emoji packs) and empty collections until hydrated from real
     * `gpui_telegram_server` or local SQLite persistence.
     */
    private fun buildCleanInitialState(): TelegramUiState {
        val stickerPacks = listOf(
            StickerPackModel("pack-dharma", "莲华禅心贴纸", true, listOf("🪷", "🙏", "☸️", "🪔", "✨", "🕊️", "🌕", "🍵", "🧘", "📿", "🏔️", "🌈")),
            StickerPackModel("pack-cyber", "极客 AI 助手", true, listOf("🤖", "🦀", "⚡", "🚀", "💎", "🛡️", "🧠", "🛰️", "🔥", "🎯", "🎉", "👀")),
            StickerPackModel("pack-animals", "表情包", true, listOf("🐶", "🐱", "🐼", "🦊", "🦄", "🐧", "🦉", "🐬", "🦋", "🐢", "🦁", "🐨")),
        )
        val slashCommands = listOf(
            SlashCommandSuggestion("/mika", "调用 Mika 本机手机智能体自动执行跨 App 任务", "@MikaPhoneBot"),
            SlashCommandSuggestion("/newbot", "打开 BotFather 创建机器人或 Coding Agent Bot", "@BotFather"),
            SlashCommandSuggestion("/moa", "启动 Hermes Mixture-of-Agents 多模型协同推理", "@HermesStudioBot"),
            SlashCommandSuggestion("/dharma", "打开全球法布施小程序", "@GlobalDharmaBot"),
            SlashCommandSuggestion("/wallet", "打开自托管 TON 钱包"),
            SlashCommandSuggestion("/compact", "请求服务端压缩当前对话上下文"),
            SlashCommandSuggestion("/new", "开启全新的智能体上下文会话"),
        )
        return TelegramUiState(
            stickerPacks = stickerPacks,
            slashCommands = slashCommands,
        )
    }
}

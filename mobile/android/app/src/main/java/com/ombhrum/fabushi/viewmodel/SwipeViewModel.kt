package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.HostEvent
import com.ombhrum.fabushi.model.SceneComment
import com.ombhrum.fabushi.model.SwipeFeedItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Pure-JVM helper: whether [item] starts directly in Explore/interactive mode (no tour/swipe gate). */
internal fun isDirectInteractiveItem(item: SwipeFeedItem): Boolean {
    if (item.appId.equals("com.fabushi.global-dharma", ignoreCase = true)) return true
    if (item.sourceKind == "hosted_web_game" ||
        item.distributionKind.equals("hostedUrl", ignoreCase = true) ||
        item.distributionKind.equals("hosted_url", ignoreCase = true)
    ) {
        return true
    }
    return when (item.assetKind.lowercase()) {
        "ui_plugin", "game2d", "game3d", "web_game" -> true
        else -> !item.tourSupported && !item.autoPlayTour
    }
}

/** Pure-JVM helper: canonical initial interaction query value (`browse` vs `explore`). */
internal fun initialInteractionModeFor(item: SwipeFeedItem): String =
    if (isDirectInteractiveItem(item)) "explore" else "browse"

/** Pure-JVM helper: builds JS command call against Desktop v2.64.0 `window.__FABUSHI_SCENE_HOST__`. */
internal fun buildSceneHostCommandScript(command: String): String {
    val safeCmd = org.json.JSONObject.quote(command)
    return """
        (function() {
          try {
            if (window.__FABUSHI_SCENE_HOST__ && typeof window.__FABUSHI_SCENE_HOST__.command === 'function') {
              window.__FABUSHI_SCENE_HOST__.command($safeCmd);
            }
          } catch (e) {}
        })();
    """.trimIndent()
}

/** Pure-JVM helper: builds JS interaction-mode switch against `window.__FABUSHI_SCENE_HOST__`. */
internal fun buildSceneHostInteractionModeScript(mode: String): String {
    val safeMode = org.json.JSONObject.quote(mode)
    return """
        (function() {
          try {
            if (window.__FABUSHI_SCENE_HOST__ && typeof window.__FABUSHI_SCENE_HOST__.setInteractionMode === 'function') {
              window.__FABUSHI_SCENE_HOST__.setInteractionMode($safeMode);
            }
          } catch (e) {}
        })();
    """.trimIndent()
}

data class SwipeUiState(
    val items: List<SwipeFeedItem> = emptyList(),
    val currentIndex: Int = 0,
    val pendingJumpPage: Int? = null,
    val muted: Boolean = false,
    val tourPlaying: Boolean = false,
    val userTookOver: Boolean = false,
    val dprTier: String = "auto", // "auto" | "turbo" | "extreme" | "crisp"
    val resolvedUrls: Map<String, String> = emptyMap(),
    val installingIds: Set<String> = emptySet(),
    val itemErrors: Map<String, String> = emptyMap(),
    val firstFrameReadyIds: Set<String> = emptySet(),
    val activeFps: Double? = null,
    val activeDrsScale: Double? = null,
    val activeCapability: String? = null,
    val commentsSceneId: String? = null,
    val comments: List<SceneComment> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Desktop v2.64.0 "刷一刷" (Swipe Feed) ViewModel:
 * - Ephemeral single-RTT `.fapp` hydration via `scenes.prepareSwipeItem` (all 108 live catalog items)
 * - Background `N+1` prefetch + cover-art shimmer (`firstFrameReadyIds`)
 * - Full `HostEvent.SceneBridgeEvent` subscription (`first_frame_ready`, `tour_state_changed`,
 *   `interaction_auto_takeover`, `swipe_next`, `swipe_prev`, `error`, FPS/DPR telemetry)
 * - WebGL2 Governor tier cycling (`auto` / `turbo` / `extreme` / `crisp`)
 */
class SwipeViewModel(
    private val client: KernelClient,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(SwipeUiState())
    val uiState: StateFlow<SwipeUiState> = _uiState.asStateFlow()

    private var eventJob: Job? = null
    private var pendingTargetAppId: String? = null

    init {
        eventJob = scope.launch {
            client.events.collect { ev ->
                if (ev is HostEvent.SceneBridgeEvent) {
                    handleSceneBridgeEvent(ev)
                }
            }
        }
    }

    fun refresh() {
        scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            client.pluginsEnsureFlagship(force = false)
            client.scenesSwipeFeed(muted = _uiState.value.muted)
                .onSuccess { feed ->
                    val initialUrls = LinkedHashMap<String, String>()
                    feed.forEach { item ->
                        if (!item.launchUrl.isNullOrBlank()) {
                            initialUrls[item.id] = item.launchUrl
                        }
                    }
                    val targetIdx = pendingTargetAppId?.let { target ->
                        feed.indexOfFirst {
                            it.appId.equals(target, ignoreCase = true) ||
                                it.slug.equals(target, ignoreCase = true)
                        }.takeIf { it >= 0 }
                    }
                    if (targetIdx != null) pendingTargetAppId = null

                    val nextIdx = (targetIdx ?: _uiState.value.currentIndex)
                        .coerceIn(0, (feed.size - 1).coerceAtLeast(0))
                    val activeItem = feed.getOrNull(nextIdx)
                    val direct = activeItem?.let(::isDirectInteractiveItem) ?: false

                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            items = feed,
                            resolvedUrls = it.resolvedUrls + initialUrls,
                            currentIndex = nextIdx,
                            pendingJumpPage = targetIdx ?: it.pendingJumpPage,
                            userTookOver = direct,
                            tourPlaying = activeItem != null && !direct && (activeItem.autoPlayTour || activeItem.tourSupported),
                        )
                    }
                    activeItem?.let {
                        resolveItemUrlIfNeeded(it)
                        feed.getOrNull(nextIdx + 1)?.let(::resolveItemUrlIfNeeded)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = err.message ?: "刷新刷一刷失败")
                    }
                }
        }
    }

    fun selectByAppId(appId: String) {
        val clean = appId.trim()
        if (clean.isEmpty()) return
        val items = _uiState.value.items
        val idx = items.indexOfFirst {
            it.appId.equals(clean, ignoreCase = true) ||
                it.slug.equals(clean, ignoreCase = true)
        }
        if (idx >= 0) {
            pendingTargetAppId = null
            _uiState.update { it.copy(pendingJumpPage = idx) }
            onPageSelected(idx)
        } else {
            pendingTargetAppId = clean
            refresh()
        }
    }

    fun requestJumpToPage(index: Int) {
        val items = _uiState.value.items
        if (items.isEmpty()) return
        val clamped = index.coerceIn(0, items.lastIndex)
        _uiState.update { it.copy(pendingJumpPage = clamped) }
    }

    fun clearPendingJumpPage() {
        _uiState.update { it.copy(pendingJumpPage = null) }
    }

    fun onPageSelected(index: Int) {
        val items = _uiState.value.items
        if (index !in items.indices) return
        val item = items[index]
        val direct = isDirectInteractiveItem(item)
        _uiState.update {
            it.copy(
                currentIndex = index,
                userTookOver = direct,
                tourPlaying = !direct && (item.autoPlayTour || item.tourSupported),
                activeFps = null,
                activeDrsScale = null,
                activeCapability = null,
            )
        }
        resolveItemUrlIfNeeded(item)
        // Prefetch N+1 in background for seamless TikTok-style swiping
        items.getOrNull(index + 1)?.let(::resolveItemUrlIfNeeded)
        item.sceneId?.let { sid ->
            scope.launch { client.scenesRecordView(sid) }
        }
    }

    fun markFirstFrameReady(itemId: String) {
        _uiState.update { st ->
            if (itemId in st.firstFrameReadyIds) st
            else st.copy(firstFrameReadyIds = st.firstFrameReadyIds + itemId)
        }
    }

    fun onUserTakeOver() {
        _uiState.update { it.copy(userTookOver = true, tourPlaying = false) }
    }

    fun toggleTour() {
        _uiState.update { st ->
            val next = !st.tourPlaying
            st.copy(tourPlaying = next, userTookOver = if (next) false else st.userTookOver)
        }
    }

    fun toggleMute() {
        _uiState.update { it.copy(muted = !it.muted) }
    }

    fun cycleDprTier() {
        val tiers = listOf("auto", "turbo", "extreme", "crisp")
        val st = _uiState.value
        val next = tiers[(tiers.indexOf(st.dprTier) + 1) % tiers.size]
        val active = st.items.getOrNull(st.currentIndex)
        _uiState.update { cur ->
            cur.copy(
                dprTier = next,
                resolvedUrls = if (active != null) cur.resolvedUrls - active.id else cur.resolvedUrls,
                firstFrameReadyIds = if (active != null) cur.firstFrameReadyIds - active.id else cur.firstFrameReadyIds,
                itemErrors = if (active != null) cur.itemErrors - active.id else cur.itemErrors,
                statusMessage = "渲染档位已切换为 ${dprTierLabel(next)}",
            )
        }
        active?.let(::resolveItemUrlIfNeeded)
    }

    fun retryItem(item: SwipeFeedItem) {
        _uiState.update { st ->
            st.copy(
                resolvedUrls = st.resolvedUrls - item.id,
                itemErrors = st.itemErrors - item.id,
                firstFrameReadyIds = st.firstFrameReadyIds - item.id,
            )
        }
        resolveItemUrlIfNeeded(item)
    }

    fun onSceneRuntimeError(itemId: String, reason: String) {
        _uiState.update { st ->
            st.copy(itemErrors = st.itemErrors + (itemId to reason))
        }
    }

    internal fun handleSceneBridgeEvent(ev: HostEvent.SceneBridgeEvent) {
        val st = _uiState.value
        val active = st.items.getOrNull(st.currentIndex) ?: return
        val targetSlug = ev.slug.ifBlank { ev.sceneId }
        val matchesActive = targetSlug.isBlank() ||
            targetSlug.equals(active.slug, ignoreCase = true) ||
            targetSlug.equals(active.appId, ignoreCase = true) ||
            targetSlug.equals(active.sceneId, ignoreCase = true) ||
            targetSlug.equals(active.id, ignoreCase = true)
        if (!matchesActive) return

        when (ev.kind.lowercase()) {
            "first_frame_ready", "ready" -> {
                _uiState.update { cur ->
                    cur.copy(
                        firstFrameReadyIds = cur.firstFrameReadyIds + active.id,
                        itemErrors = cur.itemErrors - active.id,
                        activeFps = ev.fps ?: cur.activeFps,
                        activeDrsScale = ev.drsScale ?: cur.activeDrsScale,
                        activeCapability = ev.capability ?: cur.activeCapability,
                    )
                }
            }
            "tour_state_changed" -> {
                val playing = ev.tourState.equals("playing", ignoreCase = true)
                _uiState.update { cur ->
                    cur.copy(
                        tourPlaying = playing,
                        userTookOver = if (playing) false else cur.userTookOver,
                        activeFps = ev.fps ?: cur.activeFps,
                        activeDrsScale = ev.drsScale ?: cur.activeDrsScale,
                    )
                }
            }
            "interaction_auto_takeover" -> {
                _uiState.update { it.copy(userTookOver = true, tourPlaying = false) }
            }
            "mode_changed" -> {
                val explore = ev.detail.equals("explore", ignoreCase = true)
                _uiState.update { cur ->
                    cur.copy(
                        userTookOver = explore,
                        tourPlaying = if (explore) false else cur.tourPlaying,
                    )
                }
            }
            "swipe_next" -> {
                if (st.currentIndex + 1 < st.items.size) {
                    _uiState.update { it.copy(pendingJumpPage = st.currentIndex + 1) }
                }
            }
            "swipe_prev" -> {
                if (st.currentIndex - 1 >= 0) {
                    _uiState.update { it.copy(pendingJumpPage = st.currentIndex - 1) }
                }
            }
            "error" -> {
                val detail = ev.detail?.takeIf { it.isNotBlank() } ?: "场景渲染发生异常"
                _uiState.update { cur ->
                    cur.copy(itemErrors = cur.itemErrors + (active.id to detail))
                }
            }
        }
    }

    fun toggleLike(item: SwipeFeedItem) {
        val sceneId = item.sceneId
        if (sceneId.isNullOrBlank()) {
            _uiState.update { st ->
                st.copy(
                    items = st.items.map {
                        if (it.id == item.id) {
                            val next = !it.viewerLiked
                            it.copy(
                                viewerLiked = next,
                                likeCount = (it.likeCount + if (next) 1 else -1).coerceAtLeast(0L),
                            )
                        } else it
                    },
                )
            }
            return
        }
        scope.launch {
            client.scenesToggleLike(sceneId)
                .onSuccess { (liked, count) ->
                    _uiState.update { st ->
                        st.copy(
                            items = st.items.map {
                                if (it.id == item.id) it.copy(viewerLiked = liked, likeCount = count) else it
                            },
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "点赞需要登录") } }
        }
    }

    fun toggleBookmark(item: SwipeFeedItem) {
        val sceneId = item.sceneId
        if (sceneId.isNullOrBlank()) {
            _uiState.update { st ->
                st.copy(
                    items = st.items.map {
                        if (it.id == item.id) {
                            val next = !it.viewerBookmarked
                            it.copy(
                                viewerBookmarked = next,
                                bookmarkCount = (it.bookmarkCount + if (next) 1 else -1).coerceAtLeast(0L),
                            )
                        } else it
                    },
                )
            }
            return
        }
        scope.launch {
            client.scenesToggleBookmark(sceneId)
                .onSuccess { (saved, count) ->
                    _uiState.update { st ->
                        st.copy(
                            items = st.items.map {
                                if (it.id == item.id) it.copy(viewerBookmarked = saved, bookmarkCount = count) else it
                            },
                        )
                    }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "收藏需要登录") } }
        }
    }

    fun openComments(sceneId: String) {
        scope.launch {
            _uiState.update { it.copy(commentsSceneId = sceneId, comments = emptyList()) }
            val list = client.scenesListComments(sceneId).getOrDefault(emptyList())
            if (_uiState.value.commentsSceneId == sceneId) {
                _uiState.update { it.copy(comments = list) }
            }
        }
    }

    fun addComment(content: String) {
        val sceneId = _uiState.value.commentsSceneId ?: return
        val trimmed = content.trim()
        if (trimmed.isBlank()) return
        scope.launch {
            client.scenesAddComment(sceneId, trimmed)
                .onSuccess { created ->
                    _uiState.update { it.copy(comments = listOf(created) + it.comments) }
                }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "评论需要登录") } }
        }
    }

    fun closeComments() {
        _uiState.update { it.copy(commentsSceneId = null, comments = emptyList()) }
    }

    fun reportItem(item: SwipeFeedItem, reason: String, detail: String = "") {
        val kind = when {
            !item.sceneId.isNullOrBlank() -> "code_scene"
            item.sourceKind == "hosted_web_game" ||
                item.assetKind.equals("game2d", ignoreCase = true) ||
                item.assetKind.equals("game3d", ignoreCase = true) ||
                item.assetKind.equals("web_game", ignoreCase = true) -> "game"
            else -> "mini_app"
        }
        val targetId = item.sceneId ?: item.appId ?: item.id
        scope.launch {
            client.moderationReport(kind, targetId, reason, detail)
                .onSuccess { _uiState.update { it.copy(statusMessage = "已提交举报，感谢反馈") } }
                .onFailure { err -> _uiState.update { it.copy(errorMessage = err.message ?: "举报需要登录") } }
        }
    }

    fun clearNotices() {
        _uiState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun resolveItemUrlIfNeeded(item: SwipeFeedItem) {
        if (!_uiState.value.resolvedUrls[item.id].isNullOrBlank()) return
        if (item.id in _uiState.value.installingIds) return

        val isHosted = item.sourceKind == "hosted_web_game" ||
            item.distributionKind.equals("hostedUrl", ignoreCase = true) ||
            item.distributionKind.equals("hosted_url", ignoreCase = true)
        if (isHosted && !item.launchUrl.isNullOrBlank()) {
            _uiState.update { st ->
                st.copy(
                    resolvedUrls = st.resolvedUrls + (item.id to item.launchUrl),
                    itemErrors = st.itemErrors - item.id,
                )
            }
            return
        }

        scope.launch {
            _uiState.update { it.copy(installingIds = it.installingIds + item.id, itemErrors = it.itemErrors - item.id) }
            try {
                val interaction = initialInteractionModeFor(item)
                val autoTour = !isDirectInteractiveItem(item) && (item.autoPlayTour || item.tourSupported)
                val muted = _uiState.value.muted
                val dpr = _uiState.value.dprTier

                when (item.sourceKind) {
                    "code_scene" -> {
                        val sid = item.sceneId ?: return@launch
                        client.scenesGetBundle(sid, autoTour = autoTour, muted = muted, dpr = dpr)
                            .onSuccess { url ->
                                if (url.isNotBlank()) {
                                    _uiState.update { st -> st.copy(resolvedUrls = st.resolvedUrls + (item.id to url)) }
                                } else {
                                    _uiState.update { st -> st.copy(itemErrors = st.itemErrors + (item.id to "场景地址不可用")) }
                                }
                            }
                            .onFailure { err ->
                                _uiState.update { st ->
                                    st.copy(itemErrors = st.itemErrors + (item.id to (err.message ?: "加载场景失败")))
                                }
                            }
                    }
                    else -> {
                        val appId = item.appId ?: return@launch
                        val prepared = client.scenesPrepareSwipeItem(
                            appId = appId,
                            version = item.version.takeIf { it.isNotBlank() },
                            interaction = interaction,
                            autoTour = autoTour,
                            muted = muted,
                            dpr = dpr,
                        )
                        if (prepared.isSuccess) {
                            val prep = prepared.getOrThrow()
                            val url = prep.launchUrl
                            if (!url.isNullOrBlank()) {
                                _uiState.update { st ->
                                    st.copy(
                                        resolvedUrls = st.resolvedUrls + (item.id to url),
                                        itemErrors = st.itemErrors - item.id,
                                        items = st.items.map {
                                            if (it.id == item.id) {
                                                it.copy(
                                                    launchUrl = url,
                                                    tourSupported = prep.tourSupported || it.tourSupported,
                                                    autoPlayTour = prep.autoPlayTour || it.autoPlayTour,
                                                    controlsHint = prep.controlsHint ?: it.controlsHint,
                                                    coverUrl = prep.coverUrl ?: it.coverUrl,
                                                    allowedNavOrigins = prep.allowedNavOrigins.ifEmpty { it.allowedNavOrigins },
                                                    bridgeMode = prep.bridgeMode.ifBlank { it.bridgeMode },
                                                )
                                            } else it
                                        },
                                    )
                                }
                                return@launch
                            }
                        }

                        // Fallback to plugins.launchInfo for already-installed plugins
                        if (item.installed || item.sourceKind == "installed_plugin") {
                            client.pluginsLaunchInfo(
                                appId = appId,
                                interactiveMode = interaction,
                                autoTour = autoTour,
                                muted = muted,
                                dpr = dpr,
                            ).onSuccess { info ->
                                val url = info.launchUrl
                                if (!url.isNullOrBlank()) {
                                    _uiState.update { st -> st.copy(resolvedUrls = st.resolvedUrls + (item.id to url)) }
                                    return@launch
                                }
                            }
                        }

                        val errMsg = prepared.exceptionOrNull()?.message ?: "无法加载「${item.title}」"
                        _uiState.update { st -> st.copy(itemErrors = st.itemErrors + (item.id to errMsg)) }
                    }
                }
            } finally {
                _uiState.update { it.copy(installingIds = it.installingIds - item.id) }
            }
        }
    }

    override fun onCleared() {
        eventJob?.cancel()
        super.onCleared()
    }
}

internal fun dprTierLabel(tier: String): String = when (tier.lowercase()) {
    "turbo" -> "Turbo"
    "extreme" -> "Extreme"
    "crisp" -> "Crisp"
    else -> "Auto"
}

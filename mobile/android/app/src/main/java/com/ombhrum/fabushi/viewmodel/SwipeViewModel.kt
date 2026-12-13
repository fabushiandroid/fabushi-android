package com.ombhrum.fabushi.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ombhrum.fabushi.core.*
import com.ombhrum.fabushi.model.SceneComment
import com.ombhrum.fabushi.model.SwipeFeedItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SwipeUiState(
    val items: List<SwipeFeedItem> = emptyList(),
    val currentIndex: Int = 0,
    val muted: Boolean = false,
    val tourPlaying: Boolean = true,
    val userTookOver: Boolean = false,
    val resolvedUrls: Map<String, String> = emptyMap(),
    val installingIds: Set<String> = emptySet(),
    val commentsSceneId: String? = null,
    val comments: List<SceneComment> = emptyList(),
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Desktop v2.59.0 "刷一刷" (Swipe Feed) ViewModel for live interactive 3D/game/UI plugins
 * and Code Scenes with Auto-Tour + user touch-drag takeover.
 */
class SwipeViewModel(
    private val client: KernelClient,
    scopeOverride: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: viewModelScope

    private val _uiState = MutableStateFlow(SwipeUiState())
    val uiState: StateFlow<SwipeUiState> = _uiState.asStateFlow()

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
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            items = feed,
                            resolvedUrls = it.resolvedUrls + initialUrls,
                            currentIndex = it.currentIndex.coerceIn(0, (feed.size - 1).coerceAtLeast(0)),
                        )
                    }
                    feed.firstOrNull()?.let { resolveItemUrlIfNeeded(it) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = err.message ?: "刷新刷一刷失败")
                    }
                }
        }
    }

    fun onPageSelected(index: Int) {
        val items = _uiState.value.items
        if (index !in items.indices) return
        val item = items[index]
        _uiState.update {
            it.copy(
                currentIndex = index,
                userTookOver = false,
                tourPlaying = item.autoPlayTour || item.tourSupported,
            )
        }
        resolveItemUrlIfNeeded(item)
        item.sceneId?.let { sid ->
            scope.launch { client.scenesRecordView(sid) }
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
        val kind = if (!item.sceneId.isNullOrBlank()) "code_scene" else "miniapp_package"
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

        scope.launch {
            _uiState.update { it.copy(installingIds = it.installingIds + item.id) }
            try {
                when (item.sourceKind) {
                    "code_scene" -> {
                        val sid = item.sceneId ?: return@launch
                        client.scenesGetBundle(sid, autoTour = item.autoPlayTour, muted = _uiState.value.muted)
                            .onSuccess { url ->
                                if (url.isNotBlank()) {
                                    _uiState.update { st -> st.copy(resolvedUrls = st.resolvedUrls + (item.id to url)) }
                                }
                            }
                    }
                    "catalog_plugin" -> {
                        val appId = item.appId ?: return@launch
                        client.pluginsInstallFromCatalog(appId, item.version.takeIf { it.isNotBlank() }, approvedDiff = true)
                            .onSuccess {
                                client.pluginsLaunchInfo(
                                    appId = appId,
                                    interactiveMode = "browse",
                                    autoTour = item.autoPlayTour,
                                    muted = _uiState.value.muted,
                                ).onSuccess { info ->
                                    info.launchUrl?.let { url ->
                                        _uiState.update { st ->
                                            st.copy(
                                                resolvedUrls = st.resolvedUrls + (item.id to url),
                                                items = st.items.map {
                                                    if (it.id == item.id) it.copy(installed = true, launchUrl = url) else it
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                    }
                    "installed_plugin" -> {
                        val appId = item.appId ?: return@launch
                        client.pluginsLaunchInfo(
                            appId = appId,
                            interactiveMode = "browse",
                            autoTour = item.autoPlayTour,
                            muted = _uiState.value.muted,
                        ).onSuccess { info ->
                            info.launchUrl?.let { url ->
                                _uiState.update { st -> st.copy(resolvedUrls = st.resolvedUrls + (item.id to url)) }
                            }
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(installingIds = it.installingIds - item.id) }
            }
        }
    }
}

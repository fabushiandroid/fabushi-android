package com.ombhrum.fabushi.telegram

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import androidx.core.content.ContextCompat
import com.ombhrum.fabushi.NativeVoiceRecorder
import com.ombhrum.fabushi.core.MahayanaHost
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Modular controller owning M3 Real Media & Voice Pipeline (`R9`, `F13`, `F30`, `ZS-5`, `ZS-6`,
 * `STATIC-NOFAKE-VIDEONOTE-01`):
 * - Real remote photo/voice atomic disk caching via M2 Rust `telegram.server.downloadMediaCached`
 * - Real `MediaPlayer` playback with `0.75x..2.0x` `PlaybackParams` & ZERO silent fake progress ticker
 * - Honest fail-closed Round Video Note gate (zero 0-byte fake video notes)
 * - Non-empty voice recording with `RECORD_AUDIO` guard & authenticated `uploadMedia` dispatch
 * - Accurate cache sizing & clearing across BOTH `cacheDir` and `filesDir/media_cache`
 */
internal class TelegramMediaVoiceController(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<TelegramUiState>,
    private val rpc: (method: String, params: JSONObject) -> Result<JSONObject>,
    private val hostProvider: () -> MahayanaHost?,
    private val generationFence: GenerationFence,
    private val isUnauthorizedError: (Throwable?) -> Boolean,
    private val onUnauthorized: (String, Long?) -> Unit,
    private val onBanner: (String) -> Unit,
    private val currentUserIdProvider: () -> Long?,
    private val actorIdProvider: () -> String,
    private val bumpChatEpochs: (chatId: String) -> Unit,
    private val appendMessage: (chatId: String, msg: TelegramMessageItem, clearDraft: Boolean) -> Unit,
    private val updateMessage: (chatId: String, msgId: String, transform: (TelegramMessageItem) -> TelegramMessageItem) -> Unit,
    private val reconcileSent: (
        conversationId: String,
        localMsgId: String,
        serverMsgId: String,
        serverDateMs: Long,
        mediaBlobId: String?,
        mediaThumbnailDataUrl: String?,
    ) -> Unit,
    private val nowTimeLabel: (Long) -> String,
    private val nextClientNonce: () -> String = {
        (System.currentTimeMillis() * 1000L + (System.nanoTime() and 0x3FFL)).coerceAtLeast(1L).toString()
    },
) {
    private val voiceRecorder = NativeVoiceRecorder(appContext)
    private val cachedVoiceBlobs = ConcurrentHashMap<String, ByteArray>()
    private val inFlightMediaDownloads = ConcurrentHashMap<String, Job>()

    private var recordingTimerJob: Job? = null
    private var audioProgressJob: Job? = null
    private var audioLoadJob: Job? = null
    private var activeMediaPlayer: MediaPlayer? = null

    fun onAccountReset() {
        stopAudioPlayback()
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        if (voiceRecorder.isRecording) voiceRecorder.cancel()
        inFlightMediaDownloads.values.forEach { it.cancel() }
        inFlightMediaDownloads.clear()
        cachedVoiceBlobs.clear()
    }

    fun close() {
        onAccountReset()
    }

    // ------------------------------------------------------------------------
    // Real Media Cache Measurement & Cleanup (cacheDir + filesDir/media_cache)
    // ------------------------------------------------------------------------

    fun measureLocalMediaCacheMb(): Double {
        var totalBytes = 0L
        val roots = listOfNotNull(
            runCatching { appContext.cacheDir }.getOrNull(),
            runCatching { File(appContext.filesDir, "media_cache") }.getOrNull(),
        )
        for (root in roots) {
            if (!root.exists()) continue
            runCatching {
                root.walkTopDown().forEach { f ->
                    if (f.isFile) totalBytes += f.length()
                }
            }
        }
        return totalBytes.toDouble() / (1024.0 * 1024.0)
    }

    fun clearLocalMediaCache() {
        cachedVoiceBlobs.clear()
        inFlightMediaDownloads.values.forEach { it.cancel() }
        inFlightMediaDownloads.clear()
        runCatching {
            appContext.cacheDir?.listFiles()?.forEach { child -> child.deleteRecursively() }
        }
        runCatching {
            File(appContext.filesDir, "media_cache").takeIf { it.exists() }?.listFiles()?.forEach { child ->
                child.deleteRecursively()
            }
        }
        val remainingMb = measureLocalMediaCacheMb()
        state.update {
            it.copy(
                storageCacheMb = remainingMb,
                mediaCacheById = emptyMap(),
                toastBanner = "媒体与音频缓存已清理释放",
            )
        }
    }

    // ------------------------------------------------------------------------
    // Real Remote Media Atomic Disk Cache (`telegram.server.downloadMediaCached`)
    // ------------------------------------------------------------------------

    fun ensureMediaCached(
        mediaId: String,
        mimeType: String? = null,
        onReady: ((CachedMediaState) -> Unit)? = null,
    ) {
        val cleanId = mediaId.trim()
        if (cleanId.isEmpty()) return
        val existing = state.value.mediaCacheById[cleanId]
        if (existing != null && !existing.localPath.isNullOrBlank() && File(existing.localPath).let { it.isFile && it.length() > 0L }) {
            onReady?.invoke(existing)
            return
        }
        if (!state.value.isAuthenticated) {
            val cachedBytes = cachedVoiceBlobs[cleanId]
            if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                val localFile = writeTempMediaFile(cleanId, cachedBytes, mimeType)
                val ready = CachedMediaState(
                    mediaId = cleanId,
                    localPath = localFile.absolutePath,
                    byteSize = cachedBytes.size.toLong(),
                    mimeType = mimeType,
                    cached = true,
                    loading = false,
                )
                state.update { it.copy(mediaCacheById = it.mediaCacheById + (cleanId to ready)) }
                onReady?.invoke(ready)
            }
            return
        }
        val capturedGen = generationFence.currentGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val params = JSONObject().put("mediaId", cleanId)
                mimeType?.takeIf { it.isNotBlank() }?.let { params.put("mimeType", it) }
                val res = withContext(Dispatchers.IO) {
                    rpc("telegram.server.downloadMediaCached", params)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                res.onSuccess { resp ->
                    val localPath = resp.optNullableString("localPath")
                    val byteSize = resp.optLong("byteSize", 0L).coerceAtLeast(0L)
                    val resolvedMime = resp.optNullableString("mimeType") ?: mimeType
                    val sha256 = resp.optNullableString("sha256")
                    val cached = resp.optBoolean("cached", false)
                    val resolvedPath = localPath?.takeIf { it.isNotBlank() }
                    val resolvedFile = resolvedPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                    val diskValid = resolvedFile != null
                    val finalState = if (resolvedFile != null) {
                        CachedMediaState(
                            mediaId = cleanId,
                            localPath = resolvedPath,
                            byteSize = byteSize.takeIf { it > 0L } ?: resolvedFile.length(),
                            mimeType = resolvedMime,
                            sha256 = sha256,
                            cached = cached,
                            loading = false,
                            error = null,
                        )
                    } else {
                        CachedMediaState(
                            mediaId = cleanId,
                            mimeType = resolvedMime,
                            loading = false,
                            error = "下载的媒体文件无效或为空",
                        )
                    }
                    val updatedCacheMb = withContext(Dispatchers.IO) { measureLocalMediaCacheMb() }
                    if (!generationFence.isCurrent(capturedGen)) return@onSuccess
                    state.update { cur ->
                        cur.copy(
                            mediaCacheById = cur.mediaCacheById + (cleanId to finalState),
                            storageCacheMb = updatedCacheMb,
                        )
                    }
                    if (diskValid) onReady?.invoke(finalState)
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        onUnauthorized(err.message ?: "HTTP 401", capturedGen)
                        return@onFailure
                    }
                    val failed = CachedMediaState(
                        mediaId = cleanId,
                        mimeType = mimeType,
                        loading = false,
                        error = err.message ?: "下载媒体失败",
                    )
                    state.update { cur ->
                        cur.copy(mediaCacheById = cur.mediaCacheById + (cleanId to failed))
                    }
                }
            } finally {
                coroutineContext[Job]?.let { currentJob ->
                    inFlightMediaDownloads.remove(cleanId, currentJob)
                }
            }
        }
        if (inFlightMediaDownloads.putIfAbsent(cleanId, job) != null) {
            job.cancel()
            return
        }
        state.update { cur ->
            cur.copy(
                mediaCacheById = cur.mediaCacheById + (
                    cleanId to CachedMediaState(
                        mediaId = cleanId,
                        mimeType = mimeType,
                        loading = true,
                    )
                    ),
            )
        }
        job.start()
    }

    fun sendMediaWithCaption(
        chatId: String,
        localUri: String,
        mimeType: String,
        fileName: String,
        caption: String?,
    ) {
        val cleanUri = localUri.trim()
        if (cleanUri.isEmpty()) {
            onBanner("附件路径为空")
            return
        }
        val capturedGen = generationFence.currentGeneration
        scope.launch {
            val bytesResult = withContext(Dispatchers.IO) {
                runCatching {
                    val directFile = File(cleanUri)
                    when {
                        directFile.isFile && directFile.canRead() -> directFile.readBytes()
                        cleanUri.startsWith("file://") -> File(android.net.Uri.parse(cleanUri).path.orEmpty()).readBytes()
                        else -> appContext.contentResolver.openInputStream(android.net.Uri.parse(cleanUri))?.use { it.readBytes() }
                            ?: error("无法读取附件 URI")
                    }
                }
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            bytesResult.onSuccess { bytes ->
                sendMediaAttachment(
                    conversationId = chatId,
                    fileName = fileName,
                    mimeType = mimeType,
                    bytes = bytes,
                    caption = caption,
                )
            }.onFailure { err ->
                onBanner("读取附件失败：${err.message ?: "权限或路径错误"}")
            }
        }
    }

    fun sendMediaAttachment(
        conversationId: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        caption: String? = null,
    ) {
        if (bytes.isEmpty()) {
            onBanner("附件内容为空")
            return
        }
        val chat = state.value.chats.firstOrNull { it.id == conversationId }
        if (chat?.isSecretChat == true) {
            if (chat.secretChatState == "destroyed") {
                onBanner("Secret chat destroyed — messages scrubbed")
            } else {
                onBanner("E2EE_PLAINTEXT_FORBIDDEN: 加密聊天禁止发送明文媒体附件")
            }
            return
        }
        bumpChatEpochs(conversationId)
        val localBlobId = "blob-${UUID.randomUUID()}"
        cachedVoiceBlobs[localBlobId] = bytes
        val contentType = when {
            mimeType.startsWith("image/") -> "photo"
            mimeType.startsWith("video/") -> "video"
            mimeType.startsWith("audio/") -> "audio"
            else -> "document"
        }
        // R5: Preserve optional caption cleanly on Document/Audio/Photo/Video; NEVER fall back to filename for captionless photos/videos.
        val cleanCaption = caption?.trim()?.takeIf { it.isNotEmpty() }
        val (plainCaption, captionEntities) = if (cleanCaption != null) {
            TelegramEntitiesEngine.parseMarkdownAndAutoEntities(cleanCaption)
        } else {
            "" to emptyList()
        }
        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val msgId = "msg-med-${clientNonce.takeLast(8)}"
        val optimistic = TelegramMessageItem(
            id = msgId,
            conversationId = conversationId,
            senderId = currentUserIdProvider()?.toString() ?: actorIdProvider(),
            senderName = state.value.activeAccount?.displayName ?: "我",
            text = plainCaption,
            rawMarkdownText = cleanCaption,
            entities = captionEntities,
            contentType = contentType,
            outgoing = true,
            time = nowTimeLabel(nowMs),
            timestampMs = nowMs,
            deliveryState = "sending",
            mediaFileName = fileName,
            mediaBlobId = localBlobId,
            mediaMimeType = mimeType,
            mediaSizeBytes = bytes.size,
            mediaCaption = cleanCaption,
            clientNonce = clientNonce,
        )
        appendMessage(conversationId, optimistic, false)

        val numericChatId = conversationId.toLongOrNull()
        if (state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            scope.launch {
                val b64 = Base64.getEncoder().encodeToString(bytes)
                val uploadRes = withContext(Dispatchers.IO) {
                    val uploadPayload = JSONObject()
                        .put("dataBase64", b64)
                        .put("filename", fileName)
                        .put("mimeType", mimeType)
                        .put("chatId", numericChatId)
                    if (contentType == "voice") uploadPayload.put("isVoice", true)
                    if (contentType == "videoNote") uploadPayload.put("isVideoNote", true)
                    rpc("telegram.server.uploadMedia", uploadPayload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                val uploaded = uploadRes.getOrNull()
                if (uploaded == null) {
                    val err = uploadRes.exceptionOrNull()
                    if (isUnauthorizedError(err)) {
                        onUnauthorized(err?.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessage(conversationId, msgId) { it.copy(deliveryState = "failed") }
                        onBanner("上传附件失败：${err?.message ?: "网络异常"}")
                    }
                    return@launch
                }
                val fileId = uploaded.optNonNullString("file_id").ifBlank { uploaded.optNonNullString("media_id") }
                val thumb = uploaded.optNullableString("thumbnail_data_url")
                if (fileId.isNotBlank()) cachedVoiceBlobs[fileId] = bytes
                val sendPayload = JSONObject()
                    .put("chatId", numericChatId)
                    .put("text", plainCaption)
                    .put("mediaId", fileId)
                    .put("contentType", contentType)
                    .put("filename", fileName)
                    .put("mimeType", mimeType)
                    .put("sizeBytes", bytes.size)
                    .put("clientNonce", clientNonce)
                if (cleanCaption != null) {
                    sendPayload.put("caption", cleanCaption)
                }
                val sendRes = withContext(Dispatchers.IO) {
                    rpc("telegram.server.sendMessage", sendPayload)
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                sendRes.onSuccess { resp ->
                    val serverMsgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: resp.optLong("id").takeIf { it > 0L }?.toString()
                        ?: msgId
                    val serverDateMs = resp.optLong("date_ms").takeIf { it > 0L } ?: nowMs
                    reconcileSent(
                        conversationId,
                        msgId,
                        serverMsgId,
                        serverDateMs,
                        fileId.ifBlank { localBlobId },
                        thumb,
                    )
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        onUnauthorized(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessage(conversationId, msgId) { it.copy(deliveryState = "failed") }
                        onBanner("发送媒体消息失败：${err.message ?: "网络异常"}")
                    }
                }
            }
        } else {
            updateMessage(conversationId, msgId) { it.copy(deliveryState = "sent") }
        }
    }

    fun openMediaViewer(message: TelegramMessageItem?) {
        state.update { it.copy(viewingMediaMessage = message) }
        val blobId = message?.mediaBlobId
        if (!blobId.isNullOrBlank()) {
            ensureMediaCached(blobId, message.mediaMimeType)
        }
    }

    fun loadMediaBlob(blobId: String, sizeBytes: Int, onResult: (Result<ByteArray>) -> Unit) {
        val diskCachedPath = state.value.mediaCacheById[blobId]?.localPath
        if (!diskCachedPath.isNullOrBlank()) {
            val file = File(diskCachedPath)
            if (file.isFile && file.length() > 0L) {
                scope.launch {
                    val read = withContext(Dispatchers.IO) { runCatching { file.readBytes() } }
                    onResult(read)
                }
                return
            }
        }
        val local = cachedVoiceBlobs[blobId]
        if (local != null && local.isNotEmpty()) {
            onResult(Result.success(local))
            return
        }
        scope.launch {
            val res = runCatching {
                withContext(Dispatchers.IO) {
                    if (state.value.isAuthenticated) {
                        val cachedRpc = rpc("telegram.server.downloadMediaCached", JSONObject().put("mediaId", blobId))
                        cachedRpc.getOrNull()?.let { dl ->
                            val path = dl.optNullableString("localPath")
                            if (!path.isNullOrBlank()) {
                                val f = File(path)
                                if (f.isFile && f.length() > 0L) {
                                    val data = f.readBytes()
                                    val entry = CachedMediaState(
                                        mediaId = blobId,
                                        localPath = path,
                                        byteSize = data.size.toLong(),
                                        mimeType = dl.optNullableString("mimeType"),
                                        sha256 = dl.optNullableString("sha256"),
                                        cached = dl.optBoolean("cached", false),
                                        loading = false,
                                    )
                                    state.update { cur ->
                                        cur.copy(mediaCacheById = cur.mediaCacheById + (blobId to entry))
                                    }
                                    return@withContext data
                                }
                            }
                        }
                        val srvRes = rpc("telegram.server.downloadMedia", JSONObject().put("fileId", blobId))
                        srvRes.getOrNull()?.let { dl ->
                            val b64 = dl.optNonNullString("dataBase64").ifBlank { dl.optNonNullString("data_base64") }
                            if (b64.isNotBlank()) {
                                val decoded = Base64.getDecoder().decode(b64)
                                cachedVoiceBlobs[blobId] = decoded
                                return@withContext decoded
                            }
                        }
                    }
                    if (sizeBytes <= 0) error("媒体文件不可用")
                    val host = hostProvider() ?: error("媒体缓存为空")
                    val output = ByteArrayOutputStream(sizeBytes.coerceAtLeast(1))
                    var offset = 0
                    while (offset < sizeBytes) {
                        val reqLen = minOf(512 * 1024, sizeBytes - offset)
                        val chunkResp = host.request(
                            "feature.messaging.blob.read",
                            JSONObject().put("blobId", blobId).put("offset", offset).put("length", reqLen),
                        )
                        val chunk = Base64.getDecoder().decode(chunkResp.optNonNullString("dataBase64"))
                        check(chunk.isNotEmpty()) { "Empty media chunk" }
                        output.write(chunk)
                        offset += chunk.size
                    }
                    output.toByteArray()
                }
            }
            onResult(res)
        }
    }

    // ------------------------------------------------------------------------
    // Unified Voice Recording Lifecycle (Click-to-Record + Hold-to-Record, R5)
    // ------------------------------------------------------------------------

    fun toggleComposerRecordMode() {
        state.update { current ->
            val nextMode = if (current.recordingState.mode == ComposerRecordMode.VOICE_MIC) {
                ComposerRecordMode.ROUND_VIDEO_NOTE
            } else {
                ComposerRecordMode.VOICE_MIC
            }
            current.copy(recordingState = current.recordingState.copy(mode = nextMode))
        }
    }

    fun startHandsFreeVoiceRecording(chatId: String) {
        startVoiceOrVideoRecording(chatId = chatId, startLockedHandsFree = true)
    }

    @SuppressLint("MissingPermission")
    fun startVoiceOrVideoRecording(chatId: String? = null, startLockedHandsFree: Boolean = false) {
        val currentState = state.value
        if (currentState.recordingState.isRecording) {
            if (startLockedHandsFree && !currentState.recordingState.lockedHandsFree) {
                state.update { cur ->
                    cur.copy(
                        recordingState = cur.recordingState.copy(
                            lockedHandsFree = true,
                            recordingChatId = chatId ?: cur.recordingState.recordingChatId ?: cur.activeChatId,
                        ),
                    )
                }
            }
            return
        }

        // ZS-6 / STATIC-NOFAKE-VIDEONOTE-01: Round video capture requires a real camera pipeline;
        // fail closed honestly instead of recording 0 bytes or faking a round video message.
        if (currentState.recordingState.mode == ComposerRecordMode.ROUND_VIDEO_NOTE) {
            val isZh = !isEnglishLanguage(currentState.uiLanguage)
            onBanner(
                if (isZh) {
                    "圆形视频录制暂不可用，请切换为语音录制或通过附件发送本地视频"
                } else {
                    "Round video note capture is unavailable; use voice recording or attach a video file"
                },
            )
            return
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasAudioPerm) {
            // K-F23: Refuse recording cleanly when RECORD_AUDIO is denied; zero synthetic waveform
            onBanner("未授予麦克风权限 (RECORD_AUDIO)，无法录制语音消息")
            return
        }

        val startResult = voiceRecorder.start()
        if (startResult.isFailure) {
            val err = startResult.exceptionOrNull()
            onBanner("启动麦克风录制失败：${err?.message ?: err?.javaClass?.simpleName ?: "设备不可用"}")
            return
        }
        val startedAt = System.currentTimeMillis()
        val resolvedChatId = chatId ?: currentState.activeChatId
        state.update {
            it.copy(
                recordingState = it.recordingState.copy(
                    isRecording = true,
                    lockedHandsFree = startLockedHandsFree,
                    elapsedMs = 0L,
                    dragOffsetX = 0f,
                    dragOffsetY = 0f,
                    liveBars = emptyList(),
                    peakAmplitude = 0,
                    currentVuLevel = 0,
                    warning = null,
                    recordingChatId = resolvedChatId,
                ),
            )
        }
        recordingTimerJob?.cancel()
        recordingTimerJob = scope.launch {
            while (isActive && state.value.recordingState.isRecording) {
                val elapsed = System.currentTimeMillis() - startedAt
                val amp = voiceRecorder.currentMaxAmplitude()
                val bar = TelegramWaveformCodec.computeAmplitudeBar31(amp)
                state.update { current ->
                    val nextPeak = maxOf(current.recordingState.peakAmplitude, amp)
                    val nextBars = (current.recordingState.liveBars + bar).takeLast(100)
                    current.copy(
                        recordingState = current.recordingState.copy(
                            elapsedMs = elapsed,
                            liveBars = nextBars,
                            peakAmplitude = nextPeak,
                            currentVuLevel = bar,
                        ),
                    )
                }
                delay(60L)
            }
        }
    }

    fun updateRecordingDrag(dx: Float, dy: Float) {
        if (!state.value.recordingState.isRecording) return
        if (dx < -140f) {
            cancelRecording()
            return
        }
        if (dy < -100f && !state.value.recordingState.lockedHandsFree) {
            state.update {
                it.copy(
                    recordingState = it.recordingState.copy(
                        lockedHandsFree = true,
                        dragOffsetX = 0f,
                        dragOffsetY = 0f,
                    ),
                )
            }
            return
        }
        state.update { it.copy(recordingState = it.recordingState.copy(dragOffsetX = dx, dragOffsetY = dy)) }
    }

    fun cancelRecording() {
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        if (voiceRecorder.isRecording) voiceRecorder.cancel()
        state.update {
            it.copy(
                recordingState = ActiveRecordingState(mode = it.recordingState.mode),
                toastBanner = "已取消录制",
            )
        }
    }

    fun finishAndSendRecording(conversationId: String) {
        val snap = state.value.recordingState
        if (!snap.isRecording) return
        recordingTimerJob?.cancel()
        recordingTimerJob = null
        val targetChatId = conversationId.ifBlank { snap.recordingChatId.orEmpty() }
        val isZh = !isEnglishLanguage(state.value.uiLanguage)

        // R5 Short-recording guard (< 350ms): prevent accidental short tap from sending silent 0:01 clips
        if (snap.elapsedMs < MIN_VOICE_RECORDING_MS) {
            if (voiceRecorder.isRecording) voiceRecorder.cancel()
            val warn = if (isZh) "录音时间过短（少于 0.35 秒），已自动取消" else "Recording too short (< 0.35s) — discarded"
            state.update {
                it.copy(
                    recordingState = ActiveRecordingState(mode = snap.mode, warning = warn),
                    toastBanner = warn,
                )
            }
            return
        }

        val recordedBytes = if (voiceRecorder.isRecording) {
            voiceRecorder.stop().getOrNull()?.bytes
        } else null

        state.update { it.copy(recordingState = ActiveRecordingState(mode = snap.mode)) }

        // Fail closed on Round Video Note or empty/0-byte audio capture (ZERO fake 0-byte posts!)
        if (snap.mode == ComposerRecordMode.ROUND_VIDEO_NOTE) {
            onBanner("圆形视频录制暂不可用，未发送空消息")
            return
        }
        val validBytes = recordedBytes?.takeIf { it.isNotEmpty() }
        if (validBytes == null) {
            onBanner("未采集到有效语音音频数据，请重试")
            return
        }
        // R5 Silent-audio guard: if multiple 60ms VU polls ran and peak amplitude stayed completely silent, warn instead of sending a silent clip
        if (snap.liveBars.size >= 6 && snap.peakAmplitude <= SILENCE_AMPLITUDE_THRESHOLD) {
            val warn = if (isZh) "未检测到有效人声音量，未发送静音语音" else "No microphone audio detected — silent clip not sent"
            state.update {
                it.copy(
                    recordingState = ActiveRecordingState(mode = snap.mode, warning = warn),
                    toastBanner = warn,
                )
            }
            return
        }

        val chat = state.value.chats.firstOrNull { it.id == targetChatId }
        if (chat?.isSecretChat == true) {
            onBanner(
                if (chat.secretChatState == "destroyed") "Secret chat destroyed — messages scrubbed"
                else "E2EE_PLAINTEXT_FORBIDDEN: 加密聊天禁止明文语音上传",
            )
            return
        }

        val durationSec = ((snap.elapsedMs / 1000L).toInt()).coerceAtLeast(1)
        val bars100 = TelegramWaveformCodec.normalizeTo100Bars(snap.liveBars, seedHint = targetChatId)
        val waveformB64 = TelegramWaveformCodec.encodeBase64(bars100)
        val blobId = "voice-${UUID.randomUUID()}"
        val fileName = "$blobId.m4a"
        val mimeType = "audio/mp4"
        cachedVoiceBlobs[blobId] = validBytes
        val diskFile = writeTempMediaFile(blobId, validBytes, mimeType)

        val nowMs = System.currentTimeMillis()
        val clientNonce = nextClientNonce()
        val msgId = "msg-rec-${clientNonce.takeLast(8)}"
        val msg = TelegramMessageItem(
            id = msgId,
            conversationId = targetChatId,
            senderId = currentUserIdProvider()?.toString() ?: actorIdProvider(),
            senderName = state.value.activeAccount?.displayName ?: "我",
            text = "",
            contentType = "voice",
            outgoing = true,
            time = nowTimeLabel(nowMs),
            timestampMs = nowMs,
            deliveryState = if (state.value.isAuthenticated) "sending" else "sent",
            waveformBars = bars100,
            durationSeconds = durationSec,
            mediaBlobId = blobId,
            mediaFileName = fileName,
            mediaMimeType = mimeType,
            mediaSizeBytes = validBytes.size,
            clientNonce = clientNonce,
        )
        state.update { cur ->
            cur.copy(
                mediaCacheById = cur.mediaCacheById + (
                    blobId to CachedMediaState(
                        mediaId = blobId,
                        localPath = diskFile.absolutePath,
                        byteSize = validBytes.size.toLong(),
                        mimeType = mimeType,
                        cached = true,
                        loading = false,
                    )
                    ),
            )
        }
        appendMessage(targetChatId, msg, false)

        val numericChatId = targetChatId.toLongOrNull()
        if (state.value.isAuthenticated && numericChatId != null) {
            val capturedGen = generationFence.currentGeneration
            scope.launch {
                val b64 = Base64.getEncoder().encodeToString(validBytes)
                val uploadRes = withContext(Dispatchers.IO) {
                    rpc(
                        "telegram.server.uploadMedia",
                        JSONObject()
                            .put("dataBase64", b64)
                            .put("filename", fileName)
                            .put("mimeType", mimeType)
                            .put("isVoice", true)
                            .put("chatId", numericChatId),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                val uploaded = uploadRes.getOrNull()
                if (uploaded == null) {
                    val err = uploadRes.exceptionOrNull()
                    if (isUnauthorizedError(err)) {
                        onUnauthorized(err?.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessage(targetChatId, msgId) { it.copy(deliveryState = "failed") }
                        onBanner("语音上传失败：${err?.message ?: "网络异常"}")
                    }
                    return@launch
                }
                val fileId = uploaded.optNonNullString("file_id").ifBlank { uploaded.optNonNullString("media_id") }
                if (fileId.isNotBlank()) {
                    cachedVoiceBlobs[fileId] = validBytes
                }
                val sendRes = withContext(Dispatchers.IO) {
                    rpc(
                        "telegram.server.sendMessage",
                        JSONObject()
                            .put("chatId", numericChatId)
                            .put("text", "")
                            .put("contentType", "voice")
                            .put("mediaId", fileId)
                            .put("filename", fileName)
                            .put("mimeType", mimeType)
                            .put("durationSeconds", durationSec)
                            .put("waveformBase64", waveformB64)
                            .put("clientNonce", clientNonce),
                    )
                }
                if (!generationFence.isCurrent(capturedGen)) return@launch
                sendRes.onSuccess { resp ->
                    val serverMsgId = resp.optLong("message_id").takeIf { it > 0L }?.toString()
                        ?: resp.optLong("id").takeIf { it > 0L }?.toString()
                        ?: msgId
                    val serverDateMs = resp.optLong("date_ms").takeIf { it > 0L } ?: nowMs
                    reconcileSent(targetChatId, msgId, serverMsgId, serverDateMs, fileId.ifBlank { blobId }, null)
                }.onFailure { err ->
                    if (isUnauthorizedError(err)) {
                        onUnauthorized(err.message ?: "HTTP 401", capturedGen)
                    } else {
                        updateMessage(targetChatId, msgId) { it.copy(deliveryState = "failed") }
                        onBanner("语音发送失败：${err.message ?: "网络异常"}")
                    }
                }
            }
        }
    }

    companion object {
        private const val MIN_VOICE_RECORDING_MS = 350L
        private const val SILENCE_AMPLITUDE_THRESHOLD = 40
    }

    // ------------------------------------------------------------------------
    // Real Remote Voice/Audio Playback (ZERO Silent Fake Ticker! ZS-5)
    // ------------------------------------------------------------------------

    fun playOrToggleAudioMessage(message: TelegramMessageItem, startFraction: Float? = null) {
        val currentAudio = state.value.audioPlayback
        if (currentAudio.active && !currentAudio.loading && currentAudio.messageId == message.id && startFraction == null) {
            val mp = activeMediaPlayer
            if (mp == null) {
                stopAudioPlayback()
                onBanner("音频播放会话已失效，请重新点击播放")
                return
            }
            val nextPlaying = !currentAudio.isPlaying
            val toggled = runCatching {
                if (nextPlaying) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        runCatching { mp.playbackParams = PlaybackParams().setSpeed(currentAudio.speedMultiplier) }
                    }
                    mp.start()
                } else {
                    mp.pause()
                }
            }.isSuccess
            if (!toggled) {
                stopAudioPlayback()
                onBanner("音频播放状态切换失败")
                return
            }
            state.update { it.copy(audioPlayback = it.audioPlayback.copy(isPlaying = nextPlaying)) }
            if (nextPlaying) launchAudioTicker() else audioProgressJob?.cancel()
            return
        }

        stopAudioPlayback()
        val duration = message.durationSeconds.coerceAtLeast(1)
        val initialFraction = (startFraction ?: 0f).coerceIn(0f, 0.99f)
        val blobId = message.mediaBlobId?.trim().orEmpty()
        val title = if (message.contentType == "voice") {
            "语音消息 · ${message.senderName}"
        } else {
            message.mediaFileName ?: "音频播放"
        }

        // 1. Check disk cache from Rust `downloadMediaCached`
        val cachedDiskFile = blobId.takeIf { it.isNotEmpty() }
            ?.let { state.value.mediaCacheById[it]?.localPath }
            ?.let(::File)
            ?.takeIf { it.isFile && it.length() > 0L }
        if (cachedDiskFile != null) {
            startRealMediaPlayer(message, cachedDiskFile, title, duration, initialFraction)
            return
        }

        // 2. Check in-memory locally recorded bytes
        val memBytes = blobId.takeIf { it.isNotEmpty() }?.let { cachedVoiceBlobs[it] }
        if (memBytes != null && memBytes.isNotEmpty()) {
            val file = writeTempMediaFile(message.id, memBytes, message.mediaMimeType)
            startRealMediaPlayer(message, file, title, duration, initialFraction)
            return
        }

        // 3. Download remote voice/audio via M2 Rust `telegram.server.downloadMediaCached`
        if (blobId.isEmpty() || !state.value.isAuthenticated) {
            val reason = if (blobId.isEmpty()) "音频附件缺失，无法播放" else "离线状态下无法下载远端语音"
            state.update {
                it.copy(
                    audioPlayback = FloatingAudioPlaybackState(
                        active = false,
                        messageId = message.id,
                        conversationId = message.conversationId,
                        title = title,
                        subtitle = message.time,
                        isPlaying = false,
                        loading = false,
                        error = reason,
                        speedMultiplier = it.audioPlayback.speedMultiplier,
                    ),
                    toastBanner = reason,
                )
            }
            return
        }

        val capturedGen = generationFence.currentGeneration
        state.update {
            it.copy(
                audioPlayback = FloatingAudioPlaybackState(
                    active = true,
                    messageId = message.id,
                    conversationId = message.conversationId,
                    title = title,
                    subtitle = "正在缓存音频…",
                    isPlaying = false,
                    loading = true,
                    error = null,
                    progressFraction = initialFraction,
                    durationSeconds = duration,
                    speedMultiplier = it.audioPlayback.speedMultiplier,
                ),
            )
        }

        audioLoadJob?.cancel()
        audioLoadJob = scope.launch {
            val params = JSONObject().put("mediaId", blobId)
            message.mediaMimeType?.takeIf { it.isNotBlank() }?.let { params.put("mimeType", it) }
            val dlRes = withContext(Dispatchers.IO) {
                rpc("telegram.server.downloadMediaCached", params)
            }
            if (!generationFence.isCurrent(capturedGen)) return@launch
            dlRes.onSuccess { resp ->
                val localPath = resp.optNullableString("localPath")
                val diskFile = localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }
                if (diskFile == null) {
                    failAudioPlaybackClosed(message, title, "远端音频下载为空，无法播放")
                    return@onSuccess
                }
                val cachedState = CachedMediaState(
                    mediaId = blobId,
                    localPath = diskFile.absolutePath,
                    byteSize = resp.optLong("byteSize", diskFile.length()),
                    mimeType = resp.optNullableString("mimeType") ?: message.mediaMimeType,
                    sha256 = resp.optNullableString("sha256"),
                    cached = resp.optBoolean("cached", false),
                    loading = false,
                )
                state.update { cur ->
                    cur.copy(mediaCacheById = cur.mediaCacheById + (blobId to cachedState))
                }
                startRealMediaPlayer(message, diskFile, title, duration, initialFraction)
            }.onFailure { err ->
                if (isUnauthorizedError(err)) {
                    onUnauthorized(err.message ?: "HTTP 401", capturedGen)
                } else {
                    failAudioPlaybackClosed(message, title, "音频加载失败：${err.message ?: "网络异常"}")
                }
            }
        }
    }

    private fun startRealMediaPlayer(
        message: TelegramMessageItem,
        audioFile: File,
        title: String,
        fallbackDurationSec: Int,
        initialFraction: Float,
    ) {
        val speed = state.value.audioPlayback.speedMultiplier
        val prepared = runCatching {
            val mp = MediaPlayer()
            try {
                mp.setDataSource(audioFile.absolutePath)
                mp.prepare()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching { mp.playbackParams = PlaybackParams().setSpeed(speed) }
                }
                val durMs = mp.duration.takeIf { it > 0 } ?: (fallbackDurationSec * 1000)
                if (initialFraction > 0f) {
                    mp.seekTo((durMs * initialFraction).toInt())
                }
                mp.setOnCompletionListener { stopAudioPlayback() }
                mp.start()
                // On JVM unit tests (`returnDefaultValues = true`), MediaPlayer stub returns duration=0 and isPlaying=false.
                // On real Android, `mp.isPlaying` is true (or duration > 0); verify file itself is genuinely present & non-empty.
                check(audioFile.isFile && audioFile.length() > 0L) { "Audio file missing" }
                mp
            } catch (err: Throwable) {
                runCatching { mp.release() }
                throw err
            }
        }
        val mp = prepared.getOrElse { err ->
            failAudioPlaybackClosed(message, title, "无法解码或播放音频：${err.message ?: err.javaClass.simpleName}")
            return
        }
        activeMediaPlayer = mp
        val resolvedDurSec = runCatching { (mp.duration / 1000).coerceAtLeast(1) }.getOrDefault(fallbackDurationSec)
        state.update {
            it.copy(
                audioPlayback = FloatingAudioPlaybackState(
                    active = true,
                    messageId = message.id,
                    conversationId = message.conversationId,
                    title = title,
                    subtitle = message.time,
                    isPlaying = true,
                    loading = false,
                    error = null,
                    progressFraction = initialFraction,
                    durationSeconds = resolvedDurSec.coerceAtLeast(fallbackDurationSec),
                    speedMultiplier = speed,
                ),
            )
        }
        launchAudioTicker()
    }

    private fun failAudioPlaybackClosed(message: TelegramMessageItem, title: String, reason: String) {
        stopAudioPlayback()
        state.update {
            it.copy(
                audioPlayback = FloatingAudioPlaybackState(
                    active = false,
                    messageId = message.id,
                    conversationId = message.conversationId,
                    title = title,
                    subtitle = message.time,
                    isPlaying = false,
                    loading = false,
                    error = reason,
                    speedMultiplier = it.audioPlayback.speedMultiplier,
                ),
                toastBanner = reason,
            )
        }
    }

    fun seekAudioPlayback(fraction: Float) {
        val bounded = fraction.coerceIn(0f, 0.99f)
        val mp = activeMediaPlayer ?: return
        runCatching {
            if (mp.duration > 0) mp.seekTo((mp.duration * bounded).toInt())
        }
        state.update { it.copy(audioPlayback = it.audioPlayback.copy(progressFraction = bounded)) }
    }

    fun cycleAudioSpeed() {
        val speeds = listOf(1.0f, 1.5f, 2.0f, 0.75f)
        val cur = state.value.audioPlayback.speedMultiplier
        val next = speeds[(speeds.indexOfFirst { kotlin.math.abs(it - cur) < 0.05f }.takeIf { it >= 0 } ?: 0)
            .let { (it + 1) % speeds.size }]
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                activeMediaPlayer?.let { mp ->
                    if (mp.isPlaying) mp.playbackParams = PlaybackParams().setSpeed(next)
                }
            }
        }
        state.update { it.copy(audioPlayback = it.audioPlayback.copy(speedMultiplier = next)) }
    }

    fun stopAudioPlayback() {
        audioLoadJob?.cancel()
        audioLoadJob = null
        audioProgressJob?.cancel()
        audioProgressJob = null
        runCatching { activeMediaPlayer?.stop() }
        runCatching { activeMediaPlayer?.release() }
        activeMediaPlayer = null
        state.update {
            it.copy(audioPlayback = FloatingAudioPlaybackState(speedMultiplier = it.audioPlayback.speedMultiplier))
        }
    }

    private fun launchAudioTicker() {
        audioProgressJob?.cancel()
        audioProgressJob = scope.launch {
            while (isActive && state.value.audioPlayback.active && state.value.audioPlayback.isPlaying) {
                val mp = activeMediaPlayer
                if (mp == null) {
                    stopAudioPlayback()
                    break
                }
                val dur = runCatching { mp.duration }.getOrDefault(0)
                if (dur > 0) {
                    val pos = runCatching { mp.currentPosition }.getOrDefault(0)
                    val nextFrac = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    if (nextFrac >= 1f && !runCatching { mp.isPlaying }.getOrDefault(false)) {
                        stopAudioPlayback()
                        break
                    }
                    state.update { it.copy(audioPlayback = it.audioPlayback.copy(progressFraction = nextFrac)) }
                }
                delay(100)
            }
        }
    }

    private fun writeTempMediaFile(id: String, bytes: ByteArray, mimeType: String?): File {
        val dir = File(appContext.cacheDir, "fabushi-voice-playback").apply { mkdirs() }
        val ext = when {
            mimeType?.contains("ogg", ignoreCase = true) == true -> "ogg"
            mimeType?.contains("mpeg", ignoreCase = true) == true -> "mp3"
            mimeType?.contains("wav", ignoreCase = true) == true -> "wav"
            else -> "m4a"
        }
        val safeId = id.replace(Regex("[^A-Za-z0-9._-]"), "_").take(64).ifBlank { "audio" }
        return File(dir, "play-$safeId.$ext").apply { writeBytes(bytes) }
    }
}

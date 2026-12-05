package com.ombhrum.fabushi

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.ombhrum.fabushi.telegram.TelegramGlyph
import com.ombhrum.fabushi.telegram.TelegramIcon
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidMediaViewer(
    message: ChatMessage,
    onLoadBlob: (String, Int, (Result<ByteArray>) -> Unit) -> Unit,
    onClose: () -> Unit,
    cachedLocalPath: String? = null,
    onToast: (String) -> Unit = {},
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember(message.id, cachedLocalPath) { mutableStateOf<ByteArray?>(null) }
    var file by remember(message.id, cachedLocalPath) { mutableStateOf<File?>(null) }
    var error by remember(message.id, cachedLocalPath) { mutableStateOf<String?>(null) }
    var loading by remember(message.id, cachedLocalPath) { mutableStateOf(true) }
    var saveStatusMessage by remember(message.id) { mutableStateOf<String?>(null) }
    var saving by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(message.id, cachedLocalPath) {
        loading = true
        error = null
        val diskFile = cachedLocalPath
            ?.takeIf { it.isNotBlank() }
            ?.let(::File)
            ?.takeIf { it.isFile && it.length() > 0L }
        if (diskFile != null) {
            val loaded = withContext(Dispatchers.IO) { runCatching { diskFile.readBytes() } }
            loaded.onSuccess { data ->
                if (data.isNotEmpty()) {
                    bytes = data
                    file = diskFile
                    loading = false
                    return@LaunchedEffect
                }
            }
        }
        val blobId = message.mediaBlobId
        if (blobId.isNullOrBlank()) {
            error = "媒体文件不可用"
            loading = false
        } else {
            onLoadBlob(blobId, message.mediaSizeBytes) { result ->
                result.onSuccess { loaded ->
                    if (loaded.isEmpty()) {
                        error = "媒体内容为空"
                        loading = false
                    } else {
                        bytes = loaded
                        runCatching { writeMediaCache(context, message, loaded) }
                            .onSuccess { file = it }
                            .onFailure { error = it.message }
                        loading = false
                    }
                }.onFailure {
                    error = it.message ?: "无法读取媒体"
                    loading = false
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("android-media-viewer"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color.White.copy(alpha = 0.14f),
                modifier = Modifier
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onClose),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TelegramIcon(TelegramGlyph.CHEVRON_LEFT, tint = Color.White, size = 16.dp)
                    Spacer(Modifier.width(4.dp))
                    Text("返回", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            Text(
                text = message.mediaFileName ?: when (message.contentType) {
                    "photo" -> "图片"
                    "video", "videoNote" -> "视频"
                    "voice", "audio" -> "音频"
                    else -> "文件"
                },
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (file != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.White.copy(alpha = 0.18f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = !saving) {
                            val sourceFile = file ?: return@clickable
                            saving = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    saveMediaToGalleryOrDownloads(
                                        context = context,
                                        sourceFile = sourceFile,
                                        contentType = message.contentType,
                                        mimeType = message.mediaMimeType,
                                        displayName = sanitizeMediaCacheFileName(message.mediaFileName, message.id),
                                    )
                                }
                                saving = false
                                val msg = res.fold(
                                    onSuccess = { destination -> "已保存到系统相册/下载 ($destination)" },
                                    onFailure = { err -> "保存失败：${err.message ?: err.javaClass.simpleName}" },
                                )
                                saveStatusMessage = msg
                                onToast(msg)
                            }
                        }
                        .testTag("media-viewer-save-button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (saving) "保存中…" else "保存",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color(0xFF0A84FF),
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable {
                            val sourceFile = file ?: return@clickable
                            scope.launch {
                                val staged = withContext(Dispatchers.IO) {
                                    stageMediaFileForSharing(context, sourceFile, message.mediaFileName, message.id)
                                }
                                shareMediaFile(context, staged, message.mediaMimeType, message.mediaFileName, message.id)
                            }
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TelegramIcon(TelegramGlyph.SHARE_IOS, tint = Color.White, size = 15.dp)
                        Spacer(Modifier.width(4.dp))
                        Text("分享", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        saveStatusMessage?.let { statusText ->
            Text(
                text = statusText,
                color = Color(0xFF9CD1FF),
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            when {
                loading -> CircularProgressIndicator(color = Color(0xFF0A84FF))
                error != null -> Text(error.orEmpty(), color = Color.White, modifier = Modifier.padding(24.dp))
                message.contentType == "photo" && bytes != null -> {
                    val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size) }
                    if (bitmap != null) {
                        var scale by remember(message.id) { mutableFloatStateOf(1f) }
                        var offset by remember(message.id) { mutableStateOf(Offset.Zero) }
                        var viewportSize by remember { mutableStateOf(IntSize.Zero) }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged { viewportSize = it }
                                .pointerInput(message.id) {
                                    detectTapGestures(
                                        onDoubleTap = { tapOffset ->
                                            if (scale > 1.05f) {
                                                scale = 1f
                                                offset = Offset.Zero
                                            } else {
                                                val targetScale = 2.5f
                                                scale = targetScale
                                                offset = clampMediaPanOffset(
                                                    proposed = Offset(
                                                        x = (viewportSize.width / 2f - tapOffset.x) * (targetScale - 1f),
                                                        y = (viewportSize.height / 2f - tapOffset.y) * (targetScale - 1f),
                                                    ),
                                                    scale = targetScale,
                                                    viewportWidth = viewportSize.width,
                                                    viewportHeight = viewportSize.height,
                                                )
                                            }
                                        },
                                    )
                                }
                                .pointerInput(message.id) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = clampMediaZoomScale(scale * zoom)
                                        val nextOffset = if (nextScale <= 1.01f) {
                                            Offset.Zero
                                        } else {
                                            clampMediaPanOffset(
                                                proposed = offset + pan,
                                                scale = nextScale,
                                                viewportWidth = viewportSize.width,
                                                viewportHeight = viewportSize.height,
                                            )
                                        }
                                        scale = nextScale
                                        offset = nextOffset
                                    }
                                }
                                .testTag("media-viewer-zoomable-photo"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = message.mediaFileName ?: "图片",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                        translationX = offset.x
                                        translationY = offset.y
                                    },
                            )
                        }
                    } else {
                        Text("无法解码图片", color = Color.White)
                    }
                }
                (message.contentType == "video" || message.contentType == "videoNote") && file != null -> {
                    AndroidView(
                        factory = { viewContext ->
                            VideoView(viewContext).apply {
                                val controller = MediaController(viewContext)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setVideoPath(file!!.absolutePath)
                                setOnPreparedListener { it.isLooping = false; start() }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                file != null -> {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color.White.copy(alpha = 0.12f),
                        ) {
                            Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                                TelegramIcon(TelegramGlyph.DOCUMENT_FILE, tint = Color.White, size = 34.dp)
                            }
                        }
                        Text(
                            message.mediaFileName ?: "文件",
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(message.mediaMimeType ?: "application/octet-stream", color = Color(0xFF98989D), fontSize = 13.sp)
                        val displayBytes = if (message.mediaSizeBytes > 0) {
                            message.mediaSizeBytes.toLong()
                        } else {
                            bytes?.size?.toLong() ?: file?.length() ?: 0L
                        }
                        Text(
                            android.text.format.Formatter.formatFileSize(context, displayBytes),
                            color = Color(0xFF98989D),
                            fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0A84FF),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        val sourceFile = file ?: return@clickable
                                        scope.launch {
                                            val staged = withContext(Dispatchers.IO) {
                                                stageMediaFileForSharing(context, sourceFile, message.mediaFileName, message.id)
                                            }
                                            openMediaFile(context, staged, message.mediaMimeType, message.mediaFileName, message.id)
                                        }
                                    },
                            ) {
                                Text(
                                    "用其他 App 打开",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        val sourceFile = file ?: return@clickable
                                        scope.launch {
                                            val staged = withContext(Dispatchers.IO) {
                                                stageMediaFileForSharing(context, sourceFile, message.mediaFileName, message.id)
                                            }
                                            shareMediaFile(context, staged, message.mediaMimeType, message.mediaFileName, message.id)
                                        }
                                    },
                            ) {
                                Text(
                                    "分享文件",
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun clampMediaZoomScale(rawScale: Float): Float =
    if (!rawScale.isFinite()) 1f else rawScale.coerceIn(1f, 5f)

internal fun clampMediaPanOffset(
    proposed: Offset,
    scale: Float,
    viewportWidth: Int,
    viewportHeight: Int,
): Offset {
    val safeScale = clampMediaZoomScale(scale)
    if (safeScale <= 1f || viewportWidth <= 0 || viewportHeight <= 0) return Offset.Zero
    val maxX = ((viewportWidth * (safeScale - 1f)) / 2f).coerceAtLeast(0f)
    val maxY = ((viewportHeight * (safeScale - 1f)) / 2f).coerceAtLeast(0f)
    val safeX = if (proposed.x.isFinite()) proposed.x else 0f
    val safeY = if (proposed.y.isFinite()) proposed.y else 0f
    return Offset(
        x = safeX.coerceIn(-maxX, maxX),
        y = safeY.coerceIn(-maxY, maxY),
    )
}

internal fun saveMediaToGalleryOrDownloads(
    context: Context,
    sourceFile: File,
    contentType: String,
    mimeType: String?,
    displayName: String,
): Result<String> = runCatching {
    require(sourceFile.isFile && sourceFile.length() > 0L) { "媒体文件不存在或为空" }
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: when {
        contentType == "photo" -> "image/jpeg"
        contentType == "video" || contentType == "videoNote" -> "video/mp4"
        contentType == "voice" || contentType == "audio" -> "audio/mp4"
        else -> "application/octet-stream"
    }
    val (collectionUri, relativePath, bucketLabel) = when {
        contentType == "photo" || resolvedMime.startsWith("image/", ignoreCase = true) ->
            Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_PICTURES}/Fabushi", "Pictures/Fabushi")
        contentType == "video" || contentType == "videoNote" || resolvedMime.startsWith("video/", ignoreCase = true) ->
            Triple(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_MOVIES}/Fabushi", "Movies/Fabushi")
        else ->
            Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, "${Environment.DIRECTORY_DOWNLOADS}/Fabushi", "Downloads/Fabushi")
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val insertedUri = resolver.insert(collectionUri, values)
        ?: error("MediaStore 拒绝创建目标条目")
    try {
        resolver.openOutputStream(insertedUri)?.use { output ->
            sourceFile.inputStream().buffered().use { input ->
                input.copyTo(output)
            }
        } ?: error("无法打开 MediaStore 输出流")
        val finalizeValues = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        resolver.update(insertedUri, finalizeValues, null, null)
        "$bucketLabel/$displayName"
    } catch (err: Throwable) {
        runCatching { resolver.delete(insertedUri, null, null) }
        throw err
    }
}

internal fun sanitizeMediaCacheFileName(rawName: String?, fallbackId: String): String {
    val safeFallbackId = fallbackId
        .filterNot { it.code < 0x20 || it.code == 0x7F }
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .replace("..", "_")
        .take(64)
        .ifBlank { "item" }
    val fallback = "media-$safeFallbackId"
    val cleaned = rawName
        ?.filterNot { it.code < 0x20 || it.code == 0x7F }
        ?.trim()
        .orEmpty()
    if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return fallback
    val segments = cleaned.split('/', '\\')
    if (segments.any { it.trim() == ".." }) return fallback
    val flattened = cleaned.replace('/', '-').replace('\\', '-').trim()
    if (flattened.isEmpty() || flattened == "." || flattened == "..") return fallback
    val capped = truncateMediaFileName(flattened)
    if (capped.isEmpty() || capped == "." || capped == "..") return fallback
    return capped
}

private fun truncateMediaFileName(name: String, maxChars: Int = 120, maxUtf8Bytes: Int = 200): String {
    if (name.length <= maxChars && name.toByteArray(Charsets.UTF_8).size <= maxUtf8Bytes) {
        return name
    }
    val dotIdx = name.lastIndexOf('.')
    val ext = if (dotIdx > 0 && dotIdx < name.lastIndex) {
        val candidate = name.substring(dotIdx)
        if (candidate.length in 2..12 && candidate.toByteArray(Charsets.UTF_8).size <= 24) candidate else ""
    } else {
        ""
    }
    val stem = if (ext.isNotEmpty()) name.substring(0, dotIdx) else name
    val extBytes = ext.toByteArray(Charsets.UTF_8).size
    val stemCharBudget = (maxChars - ext.length).coerceAtLeast(1)
    val stemByteBudget = (maxUtf8Bytes - extBytes).coerceAtLeast(1)
    val out = StringBuilder(minOf(stem.length, stemCharBudget) + ext.length)
    var usedBytes = 0
    var idx = 0
    while (idx < stem.length) {
        val cp = Character.codePointAt(stem, idx)
        val charCount = Character.charCount(cp)
        val cpBytes = when {
            cp <= 0x7F -> 1
            cp <= 0x7FF -> 2
            cp <= 0xFFFF -> 3
            else -> 4
        }
        if (out.length + charCount > stemCharBudget || usedBytes + cpBytes > stemByteBudget) break
        out.appendCodePoint(cp)
        usedBytes += cpBytes
        idx += charCount
    }
    out.append(ext)
    return out.toString().trim()
}

private fun writeMediaCache(context: Context, message: ChatMessage, bytes: ByteArray): File {
    val directory = File(context.cacheDir, "fabushi-media").apply { mkdirs() }
    val name = sanitizeMediaCacheFileName(message.mediaFileName, message.id)
    return File(directory, name).apply { writeBytes(bytes) }
}

internal fun stageMediaFileForSharing(
    context: Context,
    file: File,
    rawFileName: String?,
    messageId: String,
): File {
    val mediaCacheDir = runCatching { File(context.filesDir, "media_cache").canonicalFile }.getOrNull()
    val canonicalFile = runCatching { file.canonicalFile }.getOrNull()
    val isInRustMediaCache = mediaCacheDir != null && canonicalFile != null && (
        canonicalFile.parentFile == mediaCacheDir ||
            canonicalFile.path.startsWith(mediaCacheDir.path + File.separator)
        )
    if (!isInRustMediaCache) return file
    return runCatching {
        val stageDir = File(context.cacheDir, "fabushi-media").apply { mkdirs() }
        val safeName = sanitizeMediaCacheFileName(rawFileName, messageId)
        val staged = File(stageDir, safeName)
        file.copyTo(staged, overwrite = true)
        if (staged.isFile && staged.length() == file.length()) staged else file
    }.getOrDefault(file)
}

private fun mediaUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.media", file)

private fun openMediaFile(
    context: Context,
    file: File,
    mimeType: String?,
    rawFileName: String? = null,
    messageId: String = "",
) {
    val resolvedFile = stageMediaFileForSharing(context, file, rawFileName, messageId)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(mediaUri(context, resolvedFile), mimeType ?: "application/octet-stream")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        shareMediaFile(context, resolvedFile, mimeType, rawFileName, messageId)
    }
}

private fun shareMediaFile(
    context: Context,
    file: File,
    mimeType: String?,
    rawFileName: String? = null,
    messageId: String = "",
) {
    val resolvedFile = stageMediaFileForSharing(context, file, rawFileName, messageId)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType ?: "application/octet-stream"
        putExtra(Intent.EXTRA_STREAM, mediaUri(context, resolvedFile))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "分享文件"))
}

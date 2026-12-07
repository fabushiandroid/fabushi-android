package com.ombhrum.fabushi.telegram

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.delay

// ============================================================================
// Desktop Composer Resilience Guards (`E07`, `R14`) & 120+ Emoji Catalog
// ============================================================================

const val COMPOSER_MAX_MESSAGE_CHARS: Int = 100_000
const val COMPOSER_PASTE_CONVERT_THRESHOLD: Int = 4_000
const val COMPOSER_MAX_ATTACHMENTS: Int = 10
const val COMPOSER_MAX_TOTAL_ATTACHMENTS: Int = 50

@Immutable
data class ComposerAttachmentItem(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ComposerAttachmentItem) return false
        return id == other.id && fileName == other.fileName && mimeType == other.mimeType && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int =
        31 * (31 * (31 * id.hashCode() + fileName.hashCode()) + mimeType.hashCode()) + bytes.contentHashCode()
}

@Immutable
data class ComposerInputTransformResult(
    val nextText: String,
    val addedAttachment: ComposerAttachmentItem? = null,
    val notice: String? = null,
    val convertedPasteToFile: Boolean = false,
    val hitCharCap: Boolean = false,
    val hitAttachmentCap: Boolean = false,
)

/**
 * Pure-JVM composer paste & cap guard (`E07`, `R14`):
 * - Large single-change paste (`delta > 4_000` chars) converts to `pasted-text.txt` attachment chip
 *   (up to `COMPOSER_MAX_ATTACHMENTS = 10`).
 * - Total message length is strictly capped at `COMPOSER_MAX_MESSAGE_CHARS = 100_000`.
 */
fun processComposerInputChange(
    previousText: String,
    candidateText: String,
    currentAttachmentCount: Int,
    nextAttachmentIndex: Int = currentAttachmentCount + 1,
    isEnglish: Boolean = false,
): ComposerInputTransformResult {
    val delta = candidateText.length - previousText.length
    if (delta > COMPOSER_PASTE_CONVERT_THRESHOLD) {
        if (currentAttachmentCount >= COMPOSER_MAX_ATTACHMENTS) {
            return ComposerInputTransformResult(
                nextText = previousText,
                notice = if (isEnglish) "Maximum $COMPOSER_MAX_ATTACHMENTS attachments reached." else "最多可添加 $COMPOSER_MAX_ATTACHMENTS 个附件",
                hitAttachmentCap = true,
            )
        }
        val pastedSlice = extractInsertedPasteSlice(previousText, candidateText)
        val suffix = if (nextAttachmentIndex <= 1) "" else "-$nextAttachmentIndex"
        val fileName = "pasted-text$suffix.txt"
        val item = ComposerAttachmentItem(
            id = "paste-${System.nanoTime()}-$nextAttachmentIndex",
            fileName = fileName,
            mimeType = "text/plain",
            bytes = pastedSlice.toByteArray(Charsets.UTF_8),
        )
        return ComposerInputTransformResult(
            nextText = previousText,
            addedAttachment = item,
            notice = if (isEnglish) "Long paste converted to $fileName" else "长文本已转为附件 $fileName",
            convertedPasteToFile = true,
        )
    }
    if (candidateText.length > COMPOSER_MAX_MESSAGE_CHARS) {
        var cap = COMPOSER_MAX_MESSAGE_CHARS.coerceAtMost(candidateText.length)
        if (cap > 0 && cap < candidateText.length &&
            Character.isHighSurrogate(candidateText[cap - 1]) &&
            Character.isLowSurrogate(candidateText[cap])
        ) {
            cap -= 1
        }
        return ComposerInputTransformResult(
            nextText = candidateText.substring(0, cap),
            notice = if (isEnglish) "Message capped at $COMPOSER_MAX_MESSAGE_CHARS characters." else "单条消息上限为 $COMPOSER_MAX_MESSAGE_CHARS 字",
            hitCharCap = true,
        )
    }
    return ComposerInputTransformResult(nextText = candidateText)
}

private fun extractInsertedPasteSlice(previous: String, candidate: String): String {
    var prefix = 0
    val minLen = minOf(previous.length, candidate.length)
    while (prefix < minLen && previous[prefix] == candidate[prefix]) prefix++
    if (prefix > 0 && (
            (prefix < previous.length && Character.isHighSurrogate(previous[prefix - 1]) && Character.isLowSurrogate(previous[prefix])) ||
            (prefix < candidate.length && Character.isHighSurrogate(candidate[prefix - 1]) && Character.isLowSurrogate(candidate[prefix]))
        )
    ) {
        prefix -= 1
    }
    var suffix = 0
    while (suffix < (minLen - prefix) &&
        previous[previous.length - 1 - suffix] == candidate[candidate.length - 1 - suffix]
    ) suffix++
    if (suffix > 0 && (
            (suffix < previous.length &&
                Character.isHighSurrogate(previous[previous.length - suffix - 1]) &&
                Character.isLowSurrogate(previous[previous.length - suffix])) ||
            (suffix < candidate.length &&
                Character.isHighSurrogate(candidate[candidate.length - suffix - 1]) &&
                Character.isLowSurrogate(candidate[candidate.length - suffix]))
        )
    ) {
        suffix -= 1
    }
    val start = prefix.coerceIn(0, candidate.length)
    var end = (candidate.length - suffix).coerceIn(start, candidate.length)
    if (end > start && end < candidate.length &&
        Character.isHighSurrogate(candidate[end - 1]) &&
        Character.isLowSurrogate(candidate[end])
    ) {
        end -= 1
    }
    return candidate.substring(start, end).ifEmpty { candidate }
}

@Immutable
data class ComposerEmojiEntry(
    val emoji: String,
    val keywords: String,
)

@Immutable
data class ComposerEmojiCategory(
    val id: String,
    val labelZh: String,
    val labelEn: String,
    val icon: String,
    val emojis: List<ComposerEmojiEntry>,
)

val COMPOSER_EMOJI_CATEGORIES: List<ComposerEmojiCategory> = listOf(
    ComposerEmojiCategory(
        id = "smileys",
        labelZh = "表情",
        labelEn = "Smileys",
        icon = "😀",
        emojis = listOf(
            ComposerEmojiEntry("😀", "grin smile happy"), ComposerEmojiEntry("😄", "laugh smile joy"),
            ComposerEmojiEntry("😁", "beam grin"), ComposerEmojiEntry("😅", "sweat laugh"),
            ComposerEmojiEntry("😂", "joy tears laugh"), ComposerEmojiEntry("🤣", "rofl laugh"),
            ComposerEmojiEntry("😊", "blush smile warm"), ComposerEmojiEntry("😇", "angel halo"),
            ComposerEmojiEntry("🙂", "slight smile"), ComposerEmojiEntry("😉", "wink"),
            ComposerEmojiEntry("😍", "heart eyes love"), ComposerEmojiEntry("🥰", "love hearts"),
            ComposerEmojiEntry("😘", "kiss love"), ComposerEmojiEntry("😋", "yum delicious"),
            ComposerEmojiEntry("😎", "cool sunglasses"), ComposerEmojiEntry("🤩", "star struck"),
            ComposerEmojiEntry("🥳", "party celebrate"), ComposerEmojiEntry("🤔", "think hmm"),
            ComposerEmojiEntry("🤨", "skeptic eyebrow"), ComposerEmojiEntry("😐", "neutral"),
            ComposerEmojiEntry("😴", "sleep zzz tired"), ComposerEmojiEntry("🤯", "mind blown"),
            ComposerEmojiEntry("😢", "cry sad tear"), ComposerEmojiEntry("😭", "sob cry"),
        ),
    ),
    ComposerEmojiCategory(
        id = "gestures",
        labelZh = "手势",
        labelEn = "Gestures",
        icon = "👍",
        emojis = listOf(
            ComposerEmojiEntry("👍", "thumbs up ok yes"), ComposerEmojiEntry("👎", "thumbs down no"),
            ComposerEmojiEntry("👏", "clap applause"), ComposerEmojiEntry("🙌", "raise hands hooray"),
            ComposerEmojiEntry("🙏", "pray thanks please"), ComposerEmojiEntry("🤝", "handshake deal"),
            ComposerEmojiEntry("👌", "ok perfect"), ComposerEmojiEntry("✌️", "peace victory"),
            ComposerEmojiEntry("🤞", "crossed fingers luck"), ComposerEmojiEntry("🫶", "heart hands love"),
            ComposerEmojiEntry("💪", "strong muscle flex"), ComposerEmojiEntry("👋", "wave hello bye"),
            ComposerEmojiEntry("🫡", "salute respect"), ComposerEmojiEntry("✍️", "write pen"),
            ComposerEmojiEntry("👀", "eyes look watch"), ComposerEmojiEntry("🧠", "brain think smart"),
            ComposerEmojiEntry("❤️", "red heart love"), ComposerEmojiEntry("🧡", "orange heart"),
            ComposerEmojiEntry("💛", "yellow heart"), ComposerEmojiEntry("💚", "green heart"),
            ComposerEmojiEntry("💙", "blue heart"), ComposerEmojiEntry("💜", "purple heart"),
        ),
    ),
    ComposerEmojiCategory(
        id = "nature",
        labelZh = "花果",
        labelEn = "Nature",
        icon = "🌸",
        emojis = listOf(
            ComposerEmojiEntry("🌸", "cherry blossom flower"), ComposerEmojiEntry("🌼", "daisy flower"),
            ComposerEmojiEntry("🪷", "lotus bloom zen"), ComposerEmojiEntry("🌷", "tulip flower"),
            ComposerEmojiEntry("🍀", "clover luck"), ComposerEmojiEntry("🌿", "herb leaf green"),
            ComposerEmojiEntry("🍋", "lemon citrus"), ComposerEmojiEntry("🍑", "peach fruit"),
            ComposerEmojiEntry("🍎", "apple crisp"), ComposerEmojiEntry("🍓", "strawberry berry"),
            ComposerEmojiEntry("🍐", "pear fruit"), ComposerEmojiEntry("🍊", "persimmon orange"),
            ComposerEmojiEntry("☀️", "sun bright"), ComposerEmojiEntry("🌙", "moon night"),
            ComposerEmojiEntry("⭐", "star"), ComposerEmojiEntry("🌟", "glowing star"),
            ComposerEmojiEntry("✨", "sparkles magic"), ComposerEmojiEntry("🔥", "fire hot"),
            ComposerEmojiEntry("💧", "water drop"), ComposerEmojiEntry("❄️", "snow winter"),
            ComposerEmojiEntry("🌈", "rainbow"), ComposerEmojiEntry("🌊", "wave ocean"),
        ),
    ),
    ComposerEmojiCategory(
        id = "food",
        labelZh = "饮食",
        labelEn = "Food",
        icon = "☕",
        emojis = listOf(
            ComposerEmojiEntry("☕", "coffee cafe"), ComposerEmojiEntry("🍵", "tea matcha zen"),
            ComposerEmojiEntry("🧋", "boba milk tea"), ComposerEmojiEntry("🍰", "cake dessert"),
            ComposerEmojiEntry("🍕", "pizza"), ComposerEmojiEntry("🍜", "ramen noodles"),
            ComposerEmojiEntry("🥟", "dumpling"), ComposerEmojiEntry("🍣", "sushi"),
            ComposerEmojiEntry("🍔", "burger"), ComposerEmojiEntry("🍟", "fries"),
            ComposerEmojiEntry("🥑", "avocado"), ComposerEmojiEntry("🥗", "salad"),
            ComposerEmojiEntry("🥐", "croissant"), ComposerEmojiEntry("🍩", "donut"),
            ComposerEmojiEntry("🍪", "cookie"), ComposerEmojiEntry("🍫", "chocolate"),
            ComposerEmojiEntry("🍿", "popcorn"), ComposerEmojiEntry("🥂", "cheers toast"),
            ComposerEmojiEntry("🍺", "beer"), ComposerEmojiEntry("🧃", "juice"),
        ),
    ),
    ComposerEmojiCategory(
        id = "objects",
        labelZh = "效率",
        labelEn = "Work",
        icon = "🚀",
        emojis = listOf(
            ComposerEmojiEntry("🚀", "rocket launch ship"), ComposerEmojiEntry("💡", "idea bulb"),
            ComposerEmojiEntry("📌", "pin"), ComposerEmojiEntry("📎", "paperclip attach"),
            ComposerEmojiEntry("📝", "memo note"), ComposerEmojiEntry("📚", "books study"),
            ComposerEmojiEntry("💻", "laptop code dev"), ComposerEmojiEntry("📱", "phone mobile"),
            ComposerEmojiEntry("⚙️", "gear settings"), ComposerEmojiEntry("🔧", "wrench tool fix"),
            ComposerEmojiEntry("🔒", "lock secure"), ComposerEmojiEntry("🔑", "key secret"),
            ComposerEmojiEntry("🔔", "bell notify"), ComposerEmojiEntry("⏰", "alarm clock"),
            ComposerEmojiEntry("📅", "calendar schedule"), ComposerEmojiEntry("📊", "chart stats"),
            ComposerEmojiEntry("🎯", "target goal"), ComposerEmojiEntry("🎉", "party confetti"),
            ComposerEmojiEntry("🏆", "trophy win"), ComposerEmojiEntry("🎁", "gift"),
        ),
    ),
    ComposerEmojiCategory(
        id = "symbols",
        labelZh = "符号",
        labelEn = "Symbols",
        icon = "✅",
        emojis = listOf(
            ComposerEmojiEntry("✅", "check done ok"), ComposerEmojiEntry("❌", "cross cancel no"),
            ComposerEmojiEntry("⚠️", "warning alert"), ComposerEmojiEntry("‼️", "bang important"),
            ComposerEmojiEntry("❓", "question help"), ComposerEmojiEntry("💯", "100 perfect"),
            ComposerEmojiEntry("➕", "plus add"), ComposerEmojiEntry("➖", "minus"),
            ComposerEmojiEntry("➡️", "arrow right"), ComposerEmojiEntry("⬆️", "arrow up"),
            ComposerEmojiEntry("🔄", "refresh sync"), ComposerEmojiEntry("⏳", "hourglass wait"),
            ComposerEmojiEntry("🎵", "music note"), ComposerEmojiEntry("💬", "speech chat"),
            ComposerEmojiEntry("🔍", "search find"), ComposerEmojiEntry("🌐", "globe web"),
            ComposerEmojiEntry("⚡", "zap fast lightning"), ComposerEmojiEntry("🛡️", "shield protect"),
            ComposerEmojiEntry("💎", "gem diamond"), ComposerEmojiEntry("🧭", "compass explore"),
        ),
    ),
)

fun filterComposerEmojis(categoryIdx: Int, query: String): List<ComposerEmojiEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) {
        return COMPOSER_EMOJI_CATEGORIES.getOrElse(categoryIdx) { COMPOSER_EMOJI_CATEGORIES.first() }.emojis
    }
    return COMPOSER_EMOJI_CATEGORIES.flatMap { it.emojis }.filter { entry ->
        entry.emoji.contains(q) || entry.keywords.contains(q, ignoreCase = true)
    }.distinctBy { it.emoji }
}

enum class ComposerPrimaryAction {
    RECORD,
    SEND,
    STOP,
}

/**
 * Resolves the single right-hand 36dp Telegram iOS composer action slot (`R11`):
 * - While recording (hold or hands-free), keeps `RECORD` continuously mounted so drag gestures never cancel.
 * - When text or pending attachments are ready, shows Telegram Blue `↑` `SEND`.
 * - When a bot is actively streaming and the draft is empty, shows Red `STOP`.
 * - Otherwise shows Mic / Video Note `RECORD`.
 */
fun resolveComposerPrimaryAction(
    canSend: Boolean,
    isRecording: Boolean,
    isBotGenerating: Boolean,
): ComposerPrimaryAction = when {
    isRecording -> ComposerPrimaryAction.RECORD
    canSend -> ComposerPrimaryAction.SEND
    isBotGenerating -> ComposerPrimaryAction.STOP
    else -> ComposerPrimaryAction.RECORD
}

fun resolveEmojiPanelTabs(isEnglish: Boolean): List<String> =
    if (isEnglish) listOf("Emoji", "Stickers", "GIF") else listOf("表情", "贴纸", "GIF")

/**
 * Sleek Single-Bar Telegram iOS Translucent Composer (`R11`, `R14`, `E07`):
 * - Translucent `50dp` frosted bar (`palette.frostedBarBg`) with left Paperclip + optional compact
 *   Telegram Blue `Menu` pill (bots only), center `20dp` elevated pill input with inside Emoji &
 *   compact bot `/` / tools trigger, and right single animated `36dp` slot morphing smoothly between
 *   Mic/Video Note, Telegram Blue `↑` Send, and Red Stop.
 * - Automatic `>4,000`-char paste-to-`pasted-text.txt` attachment chips + `100,000`-char & `10`-attachment caps.
 * - Multi-pack Sticker tab switcher + 6-category searchable 120+ Emoji picker with localized tabs.
 */
@Composable
fun TelegramComposer(
    chat: TelegramChatItem,
    draftText: String,
    replyTarget: TelegramMessageItem?,
    editTarget: TelegramMessageItem?,
    recordingState: ActiveRecordingState,
    slashCommands: List<SlashCommandSuggestion>,
    stickerPacks: List<StickerPackModel>,
    gifCatalog: List<GifItemModel>,
    onDraftChange: (String) -> Unit,
    onClearReplyOrEdit: () -> Unit,
    onSendMessage: (text: String, silent: Boolean, scheduledAtMs: Long?, overrideTtl: Int?) -> Unit,
    onSendSticker: (emoji: String, packTitle: String) -> Unit,
    onSendGif: (GifItemModel) -> Unit,
    onOpenAttachmentSheet: () -> Unit,
    onOpenMiniApp: (String) -> Unit = {},
    onToggleRecordMode: () -> Unit = {},
    onStartRecording: () -> Unit,
    onPermissionDenied: (String) -> Unit,
    onDragRecording: (Float, Float) -> Unit,
    onCancelRecording: () -> Unit,
    onFinishRecording: () -> Unit,
    contextUsage: ContextUsageState? = null,
    onOpenContextUsage: () -> Unit = {},
    currentModel: String? = null,
    onOpenModelPicker: () -> Unit = {},
    isBotGenerating: Boolean = false,
    onStopGeneration: () -> Unit = {},
    mentionCandidates: List<Pair<String, String>> = emptyList(),
    skillSuggestions: List<Pair<String, String>> = emptyList(),
    onSendMedia: (name: String, mime: String, bytes: ByteArray) -> Unit = { _, _, _ -> },
    onToast: (String) -> Unit = {},
    hapticsEnabled: Boolean = LocalTelegramPalette.current.settings.chatDetails.hapticsEnabled,
    onStartHandsFreeRecording: () -> Unit = onStartRecording,
    onLockRecording: () -> Unit = { onDragRecording(0f, -240f) },
    activeInlineBotResults: List<BotInlineResultItem> = emptyList(),
    onQueryInlineBot: (botUsername: String, query: String) -> Unit = { _, _ -> },
    onSelectInlineResult: (BotInlineResultItem) -> Unit = {},
    onClearInlineResults: () -> Unit = {},
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val latestRecordingState by rememberUpdatedState(recordingState)

    val isSecretDestroyed = chat.isSecretChat && chat.secretChatState.equals("destroyed", ignoreCase = true)
    if (isSecretDestroyed) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.frostedBarBg)
                .navigationBarsPadding()
                .testTag("secret-chat-destroyed-composer-lock"),
        ) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.frostedBarDivider))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.destructiveRed.copy(alpha = 0.10f))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                TelegramIcon(TelegramGlyph.LOCK_CLOSED, tint = palette.destructiveRed, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (strings.isEnglish) {
                        "Secret chat destroyed — messages scrubbed"
                    } else {
                        "秘密聊天已销毁 — 消息已擦除，无法继续发送"
                    },
                    color = palette.destructiveRed,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        return
    }

    var pendingAttachments by remember(chat.id) { mutableStateOf<List<ComposerAttachmentItem>>(emptyList()) }
    var pasteCounter by remember(chat.id) { mutableIntStateOf(0) }
    var emojiCategoryIdx by remember { mutableIntStateOf(0) }
    var emojiSearchQuery by remember { mutableStateOf("") }
    var selectedStickerPackId by remember(stickerPacks) { mutableStateOf(stickerPacks.firstOrNull()?.id) }
    var pendingHandsFreeAfterPerm by remember { mutableStateOf(false) }
    var showBotToolsPopover by remember(chat.id) { mutableStateOf(false) }

    var tfv by remember(chat.id) { mutableStateOf(TextFieldValue(draftText, TextRange(draftText.length))) }
    LaunchedEffect(draftText) {
        if (draftText != tfv.text) {
            tfv = TextFieldValue(draftText, TextRange(draftText.length))
        }
    }

    // R11: Debounced inline `@bot <query>` trigger
    LaunchedEffect(tfv.text, chat.id) {
        val raw = tfv.text
        val m = Regex("""^@([A-Za-z0-9_]{3,32})\s+(.*)$""").matchEntire(raw)
        if (m != null) {
            delay(220L)
            onQueryInlineBot(m.groupValues[1], m.groupValues[2].trim())
        } else if (activeInlineBotResults.isNotEmpty()) {
            onClearInlineResults()
        }
    }

    var showEmojiPanel by remember { mutableStateOf(false) }
    var emojiPanelTab by remember { mutableIntStateOf(0) } // 0=Emoji, 1=Stickers, 2=GIF

    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingHandsFreeAfterPerm) onStartHandsFreeRecording() else onStartRecording()
        } else {
            onPermissionDenied(
                if (strings.isEnglish) "Microphone permission is required to record voice messages."
                else "未授予麦克风权限，无法录制语音消息",
            )
        }
        pendingHandsFreeAfterPerm = false
    }

    fun requestOrStartRecording(handsFree: Boolean = false) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            if (handsFree) onStartHandsFreeRecording() else onStartRecording()
        } else {
            pendingHandsFreeAfterPerm = handsFree
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val effectiveSlashCommands = remember(chat.isBot, slashCommands, strings.isEnglish) {
        if (slashCommands.isNotEmpty() || !chat.isBot) {
            slashCommands
        } else {
            listOf(
                SlashCommandSuggestion("/start", if (strings.isEnglish) "Start or restart bot" else "开始 / 重启机器人"),
                SlashCommandSuggestion("/compact", if (strings.isEnglish) "Compact conversation context" else "压缩当前上下文"),
                SlashCommandSuggestion("/new", if (strings.isEnglish) "Start a fresh context session" else "开启新对话上下文"),
                SlashCommandSuggestion("/help", if (strings.isEnglish) "Show available commands" else "查看能力与帮助"),
                SlashCommandSuggestion("/status", if (strings.isEnglish) "Check current status" else "查看运行状态"),
            )
        }
    }

    val matchingCommands = remember(tfv.text, effectiveSlashCommands) {
        if (tfv.text.startsWith("/") && !tfv.text.contains(" ")) {
            effectiveSlashCommands.filter { it.command.startsWith(tfv.text, ignoreCase = true) }
        } else {
            emptyList()
        }
    }

    val activeToken = remember(tfv.text) {
        tfv.text.substringAfterLast(' ', tfv.text)
    }
    val matchingMentions = remember(activeToken, mentionCandidates) {
        if (activeToken.startsWith("@") && mentionCandidates.isNotEmpty()) {
            val needle = activeToken.removePrefix("@")
            mentionCandidates.filter { (handle, label) ->
                needle.isEmpty() || handle.contains(needle, ignoreCase = true) || label.contains(needle, ignoreCase = true)
            }.take(6)
        } else emptyList()
    }
    val matchingSkills = remember(activeToken, skillSuggestions) {
        if (activeToken.startsWith("$") && skillSuggestions.isNotEmpty()) {
            val needle = activeToken.removePrefix("$")
            skillSuggestions.filter { (slug, label) ->
                needle.isEmpty() || slug.contains(needle, ignoreCase = true) || label.contains(needle, ignoreCase = true)
            }.take(6)
        } else emptyList()
    }

    val canSend = canSubmitComposer(tfv.text, attachmentCount = pendingAttachments.size)
    val miniAppId = chat.miniAppPluginId?.takeIf { it.isNotBlank() }
    val hasBotTools = chat.isBot && (contextUsage != null || !currentModel.isNullOrBlank())

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(palette.frostedBarBg)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.frostedBarDivider))

        // On-demand Collapsible Bot Tools Popover (tucked cleanly out of permanent composer height!)
        AnimatedVisibility(visible = showBotToolsPopover && chat.isBot && !recordingState.isRecording) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.insetCardBg,
                shadowElevation = if (palette.isDark) 0.dp else 3.dp,
                border = if (palette.isDark) BorderStroke(0.5.dp, palette.frostedBarDivider) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("composer-bot-tools-popover"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    contextUsage?.let { usage ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(palette.inputBg)
                                .clickable {
                                    showBotToolsPopover = false
                                    onOpenContextUsage()
                                }
                                .padding(end = 9.dp, start = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            ComposerContextRing(
                                usage = usage,
                                palette = palette,
                                onClick = {
                                    showBotToolsPopover = false
                                    onOpenContextUsage()
                                },
                                sizeDp = 18.dp,
                            )
                            Text(
                                text = "${usage.usedPercentRounded}%",
                                color = palette.primaryText,
                                style = TelegramTypography.metaTimestamp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (!currentModel.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.inputBg,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    showBotToolsPopover = false
                                    onOpenModelPicker()
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                TelegramIcon(TelegramGlyph.HERMES_SPARK, tint = palette.primaryAccent, size = 13.dp)
                                Text(
                                    text = currentModel,
                                    color = palette.primaryText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (isBotGenerating) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.destructiveRed.copy(alpha = 0.14f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    showBotToolsPopover = false
                                    onStopGeneration()
                                },
                        ) {
                            Text(
                                text = if (strings.isEnglish) "Stop" else "停止",
                                color = palette.destructiveRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable { showBotToolsPopover = false },
                        contentAlignment = Alignment.Center,
                    ) {
                        TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 13.dp)
                    }
                }
            }
        }

        // Removable Pending Attachment Chips Strip (`E07` paste-to-file / 10-attachment cap)
        if (pendingAttachments.isNotEmpty() && !recordingState.isRecording) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .testTag("composer-attachment-chips"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(pendingAttachments, key = { it.id }) { att ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.groupedRowBg,
                        border = BorderStroke(0.6.dp, palette.groupedBorder),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            TelegramIcon(TelegramGlyph.DOCUMENT_FILE, tint = palette.primaryAccent, size = 14.dp)
                            Text(
                                text = "${att.fileName} (${(att.bytes.size / 1024).coerceAtLeast(1)} KB)",
                                color = palette.primaryText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { pendingAttachments = pendingAttachments.filterNot { it.id == att.id } },
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 11.dp)
                            }
                        }
                    }
                }
            }
        }

        // @ Mention Autocomplete Popup (supports @everyone in groups + agents/contacts)
        if (matchingMentions.isNotEmpty()) {
            Surface(
                color = palette.modalBg,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp),
            ) {
                LazyColumn {
                    items(matchingMentions, key = { it.first }) { (handle, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val prefix = tfv.text.removeSuffix(activeToken)
                                    val inserted = "$prefix@${handle.trimStart('@')} "
                                    tfv = TextFieldValue(inserted, TextRange(inserted.length))
                                    onDraftChange(inserted)
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "@${handle.trimStart('@')}",
                                color = palette.primaryAccent,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = label,
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                    }
                }
            }
        }

        // $ Skill / Connected App Autocomplete Popup
        if (matchingSkills.isNotEmpty()) {
            Surface(
                color = palette.modalBg,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp),
            ) {
                LazyColumn {
                    items(matchingSkills, key = { it.first }) { (slug, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val prefix = tfv.text.removeSuffix(activeToken)
                                    val inserted = "$prefix\$$slug "
                                    tfv = TextFieldValue(inserted, TextRange(inserted.length))
                                    onDraftChange(inserted)
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "\$$slug",
                                color = palette.primaryAccent,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = label,
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                    }
                }
            }
        }

        // Slash Command Autocomplete Popup
        if (matchingCommands.isNotEmpty()) {
            Surface(
                color = palette.modalBg,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth().heightIn(max = 176.dp),
            ) {
                LazyColumn {
                    items(matchingCommands, key = { it.command }) { suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val inserted = "${suggestion.command} "
                                    tfv = TextFieldValue(inserted, TextRange(inserted.length))
                                    onDraftChange(inserted)
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = suggestion.command,
                                color = palette.primaryAccent,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = suggestion.description,
                                color = palette.secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TelegramHairlineDivider(Modifier.padding(start = 16.dp))
                    }
                }
            }
        }

        // Inline `@bot <query>` Results Picker (`R11`)
        if (activeInlineBotResults.isNotEmpty() && !recordingState.isRecording) {
            Surface(
                color = palette.modalBg,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .testTag("composer-inline-bot-results"),
            ) {
                LazyColumn {
                    items(activeInlineBotResults, key = { "${it.botUsername}:${it.id}" }) { res ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectInlineResult(res)
                                    tfv = TextFieldValue("")
                                    onDraftChange("")
                                    onClearInlineResults()
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TelegramIcon(TelegramGlyph.BOT_ROBOT, tint = palette.primaryAccent, size = 18.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = res.title,
                                    color = palette.primaryText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (res.description.isNotBlank()) {
                                    Text(
                                        text = res.description,
                                        color = palette.secondaryText,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = res.resultType,
                                color = palette.primaryAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        TelegramHairlineDivider(Modifier.padding(start = 14.dp))
                    }
                }
            }
        }

        // Short / Silent Voice Recording Guard Feedback (`R5`)
        if (!recordingState.warning.isNullOrBlank()) {
            Surface(
                color = palette.warningSoftBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice-recording-warning-banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelegramIcon(TelegramGlyph.INFO_CIRCLE, tint = palette.warningTextColor, size = 14.dp)
                    Text(
                        text = recordingState.warning,
                        color = palette.warningTextColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Reply / Edit Banner (cleartext edit suppressed on Secret Chats per R3)
        val effectiveEditTarget = if (chat.isSecretChat) null else editTarget
        if (replyTarget != null || effectiveEditTarget != null) {
            val isEdit = effectiveEditTarget != null
            val target = effectiveEditTarget ?: replyTarget!!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.frostedBarBg)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(palette.primaryAccent),
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isEdit) {
                            if (strings.isEnglish) "Editing Message" else "正在编辑消息"
                        } else {
                            (if (strings.isEnglish) "Reply to " else "回复 ") + target.senderName
                        },
                        color = palette.primaryAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = target.text.ifBlank {
                            target.mediaFileName ?: if (strings.isEnglish) "Media" else "[媒体消息]"
                        },
                        color = palette.secondaryText,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClearReplyOrEdit),
                    contentAlignment = Alignment.Center,
                ) {
                    TelegramIcon(TelegramGlyph.CLOSE, tint = palette.secondaryText, size = 15.dp)
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.frostedBarDivider))
        }

        // Unified Hands-Free Voice Recording Strip (click-to-record OR slid-up lock, live 60ms timer + real VU bars)
        if (recordingState.isRecording && recordingState.handsFree) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .background(palette.frostedBarBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("voice-recording-handsfree-bar"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(palette.destructiveRed),
                )
                val totalDecis = (recordingState.elapsedMs / 100L).coerceAtLeast(0L)
                val mins = (totalDecis / 600L).toInt()
                val secs = ((totalDecis / 10L) % 60L).toInt()
                val tenths = (totalDecis % 10L).toInt()
                Text(
                    text = String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths),
                    color = palette.primaryText,
                    style = TelegramTypography.metaTimestamp,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                ComposerLiveVuWaveform(
                    bars = recordingState.vuBars,
                    currentLevel = recordingState.currentVuLevel,
                    barColor = palette.primaryAccent,
                    mutedColor = palette.borderColor,
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp),
                )
                TextButton(
                    onClick = onCancelRecording,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(strings.cancel, color = palette.destructiveRed, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(palette.primaryAccent)
                        .clickable(onClick = onFinishRecording)
                        .testTag("voice-recording-send-button"),
                    contentAlignment = Alignment.Center,
                ) {
                    TelegramIcon(TelegramGlyph.ARROW_UP, tint = Color.White, size = 18.dp)
                }
            }
        } else {
            val primaryAction = resolveComposerPrimaryAction(
                canSend = canSend,
                isRecording = recordingState.isRecording,
                isBotGenerating = isBotGenerating,
            )
            // Single sleek translucent 50dp Telegram iOS Composer Bar:
            // Child 0 (weight 1f) swaps between normal input pill and live recording status pill;
            // Child 1 (single 36dp animated slot) keeps RECORD mounted across isRecording false -> true!
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("apple-messages-composer-row"),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (recordingState.isRecording) {
                        // Active hold-to-record status pill with real VU bars + Lock/Cancel affordances
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 38.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.insetCardBg)
                                .border(0.75.dp, palette.destructiveRed.copy(alpha = 0.50f), RoundedCornerShape(20.dp))
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("voice-recording-hold-bar"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(palette.destructiveRed),
                            )
                            val totalDecis = (recordingState.elapsedMs / 100L).coerceAtLeast(0L)
                            val mins = (totalDecis / 600L).toInt()
                            val secs = ((totalDecis / 10L) % 60L).toInt()
                            val tenths = (totalDecis % 10L).toInt()
                            Text(
                                text = String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths),
                                color = palette.primaryText,
                                style = TelegramTypography.metaTimestamp,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            ComposerLiveVuWaveform(
                                bars = recordingState.vuBars,
                                currentLevel = recordingState.currentVuLevel,
                                barColor = palette.destructiveRed,
                                mutedColor = palette.borderColor,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(22.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(palette.inputBg)
                                    .clickable(onClick = onLockRecording)
                                    .testTag("voice-recording-lock-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.LOCK_CLOSED, tint = palette.primaryAccent, size = 13.dp)
                            }
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onCancelRecording),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(TelegramGlyph.CLOSE, tint = palette.destructiveRed, size = 14.dp)
                            }
                        }
                    } else {
                        // Left borderless Telegram iOS Paperclip button -> hoisted root attachment sheet
                        Box(
                            modifier = Modifier
                                .padding(bottom = 1.dp)
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    showEmojiPanel = false
                                    showBotToolsPopover = false
                                    onOpenAttachmentSheet()
                                }
                                .testTag("telegram-attach-button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            TelegramIcon(TelegramGlyph.PAPERCLIP, tint = palette.secondaryText, size = 22.dp)
                        }

                        // Optional compact Telegram Blue `Menu` pill ONLY when bot has MiniApp or commands
                        if (chat.isBot && (miniAppId != null || effectiveSlashCommands.isNotEmpty())) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = palette.primaryAccent,
                                modifier = Modifier
                                    .padding(bottom = 3.dp)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        showEmojiPanel = false
                                        if (miniAppId != null) {
                                            showBotToolsPopover = false
                                            onOpenMiniApp(miniAppId)
                                        } else if (hasBotTools) {
                                            showBotToolsPopover = !showBotToolsPopover
                                        } else {
                                            val nextText = if (tfv.text.startsWith("/")) "" else "/"
                                            tfv = TextFieldValue(nextText, TextRange(nextText.length))
                                            onDraftChange(nextText)
                                        }
                                    }
                                    .testTag("composer-bot-menu-button"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    TelegramIcon(TelegramGlyph.HAMBURGER, tint = Color.White, size = 12.dp)
                                    Text(
                                        text = if (miniAppId != null) {
                                            if (strings.isEnglish) "App" else "应用"
                                        } else {
                                            if (strings.isEnglish) "Menu" else "菜单"
                                        },
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        // Center 20dp Telegram iOS Pill Input
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 38.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.insetCardBg)
                                .border(
                                    0.5.dp,
                                    if (chat.isSecretChat) palette.secretGreen.copy(alpha = 0.55f) else palette.frostedBarDivider,
                                    RoundedCornerShape(20.dp),
                                )
                                .padding(start = 13.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (chat.isSecretChat) {
                                TelegramIcon(TelegramGlyph.SECRET_SHIELD, tint = palette.secretGreen, size = 14.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 3.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                if (tfv.text.isEmpty()) {
                                    Text(
                                        text = if (chat.isSecretChat) {
                                            if (strings.isEnglish) "Encrypted message…" else "端到端加密消息…"
                                        } else {
                                            strings.composerPlaceholder
                                        },
                                        color = palette.hintText,
                                        fontSize = 15.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                BasicTextField(
                                    value = tfv,
                                    onValueChange = { next ->
                                        val transformed = processComposerInputChange(
                                            previousText = tfv.text,
                                            candidateText = next.text,
                                            currentAttachmentCount = pendingAttachments.size,
                                            nextAttachmentIndex = pasteCounter + 1,
                                            isEnglish = strings.isEnglish,
                                        )
                                        if (transformed.addedAttachment != null) {
                                            pasteCounter += 1
                                            pendingAttachments = pendingAttachments + transformed.addedAttachment
                                        }
                                        transformed.notice?.let(onToast)
                                        val finalTfv = if (transformed.nextText == next.text) {
                                            next
                                        } else {
                                            TextFieldValue(transformed.nextText, TextRange(transformed.nextText.length))
                                        }
                                        tfv = finalTfv
                                        onDraftChange(finalTfv.text)
                                    },
                                    maxLines = 5,
                                    textStyle = TelegramTypography.messageBody.copy(
                                        color = palette.primaryText,
                                    ),
                                    cursorBrush = SolidColor(palette.searchCursorColor),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("telegram-composer-input"),
                                )
                            }

                            if (tfv.text.length >= COMPOSER_MAX_MESSAGE_CHARS - 2000) {
                                Text(
                                    text = "${tfv.text.length / 1000}K/100K",
                                    color = if (tfv.text.length >= COMPOSER_MAX_MESSAGE_CHARS) palette.destructiveRed else palette.warningTextColor,
                                    style = TelegramTypography.metaTimestamp,
                                    fontSize = 10.sp,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                            }

                            // Subtle `/` bot command icon inside right of input pill (bot chats only)
                            if (chat.isBot) {
                                val slashActive = tfv.text.startsWith("/")
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(if (slashActive) palette.primaryAccent.copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable {
                                            showEmojiPanel = false
                                            val nextText = if (tfv.text.startsWith("/")) "" else "/"
                                            tfv = TextFieldValue(nextText, TextRange(nextText.length))
                                            onDraftChange(nextText)
                                        }
                                        .testTag("composer-bot-slash-button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "/",
                                        color = if (slashActive) palette.primaryAccent else palette.secondaryText,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                }
                                if (hasBotTools && miniAppId != null) {
                                    // Compact context/model popover trigger when blue Menu pill launches MiniApp
                                    if (contextUsage != null) {
                                        ComposerContextRing(
                                            usage = contextUsage,
                                            palette = palette,
                                            onClick = { showBotToolsPopover = !showBotToolsPopover },
                                            sizeDp = 17.dp,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(CircleShape)
                                                .clickable { showBotToolsPopover = !showBotToolsPopover },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            TelegramIcon(
                                                glyph = TelegramGlyph.HERMES_SPARK,
                                                tint = if (showBotToolsPopover) palette.primaryAccent else palette.secondaryText,
                                                size = 16.dp,
                                            )
                                        }
                                    }
                                }
                            }

                            // Inside-right Emoji / Sticker picker toggle
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        showBotToolsPopover = false
                                        showEmojiPanel = !showEmojiPanel
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(
                                    glyph = TelegramGlyph.EMOJI_SMILE,
                                    tint = if (showEmojiPanel) palette.primaryAccent else palette.secondaryText,
                                    size = 20.dp,
                                    filled = showEmojiPanel,
                                )
                            }
                        }
                    }
                }

                // Single Animated 36dp Right Circular Action Slot (Mic/Video Note <-> Blue ↑ Send <-> Red Stop)
                AnimatedContent(
                    targetState = primaryAction,
                    transitionSpec = {
                        (scaleIn(initialScale = 0.72f, animationSpec = tween(150)) + fadeIn(tween(140)))
                            .togetherWith(scaleOut(targetScale = 0.72f, animationSpec = tween(120)) + fadeOut(tween(110)))
                    },
                    label = "composer-primary-action",
                    modifier = Modifier.padding(bottom = 1.dp),
                ) { action ->
                    when (action) {
                        ComposerPrimaryAction.SEND -> {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.primaryAccent)
                                    .clickable {
                                        val textToSend = tfv.text.trim()
                                        val attachmentsToSend = pendingAttachments
                                        if (canSubmitComposer(textToSend, attachmentsToSend.size)) {
                                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            showBotToolsPopover = false
                                            attachmentsToSend.forEach { att ->
                                                onSendMedia(att.fileName, att.mimeType, att.bytes)
                                            }
                                            pendingAttachments = emptyList()
                                            if (textToSend.isNotEmpty()) {
                                                onSendMessage(textToSend, false, null, null)
                                                tfv = TextFieldValue("")
                                            }
                                        }
                                    }
                                    .testTag("telegram-send-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(
                                    glyph = TelegramGlyph.ARROW_UP,
                                    tint = Color.White,
                                    size = 18.dp,
                                )
                            }
                        }

                        ComposerPrimaryAction.STOP -> {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(palette.destructiveRed)
                                    .clickable {
                                        if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onStopGeneration()
                                    }
                                    .testTag("telegram-stop-generation-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.White),
                                )
                            }
                        }

                        ComposerPrimaryAction.RECORD -> {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(if (recordingState.isRecording) palette.destructiveRed else Color.Transparent)
                                    .pointerInput(chat.id, hapticsEnabled) {
                                        var totalDragX = 0f
                                        var totalDragY = 0f
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                totalDragX = 0f
                                                totalDragY = 0f
                                                if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                requestOrStartRecording(handsFree = false)
                                            },
                                            onDragEnd = {
                                                if (latestRecordingState.isRecording && !latestRecordingState.handsFree) {
                                                    onFinishRecording()
                                                }
                                            },
                                            onDragCancel = {
                                                if (latestRecordingState.isRecording && !latestRecordingState.handsFree) {
                                                    onCancelRecording()
                                                }
                                            },
                                            onDrag = { _, dragAmount ->
                                                totalDragX += dragAmount.x
                                                totalDragY += dragAmount.y
                                                onDragRecording(totalDragX, totalDragY)
                                            },
                                        )
                                    }
                                    .clickable {
                                        if (latestRecordingState.isRecording) {
                                            onFinishRecording()
                                        } else {
                                            if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            requestOrStartRecording(handsFree = true)
                                        }
                                    }
                                    .testTag("telegram-record-button"),
                                contentAlignment = Alignment.Center,
                            ) {
                                TelegramIcon(
                                    glyph = if (recordingState.mode == ComposerRecordMode.ROUND_VIDEO_NOTE) TelegramGlyph.VIDEO_ROUND else TelegramGlyph.MIC,
                                    tint = if (recordingState.isRecording) Color.White else palette.secondaryText,
                                    size = 21.dp,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Inline Emoji / Sticker / Honest GIF Panel (Localized EN/ZH iOS Segmented Tabs)
        if (showEmojiPanel) {
            val localizedTabs = remember(strings.isEnglish) { resolveEmojiPanelTabs(strings.isEnglish) }
            Surface(
                color = palette.frostedBarBg,
                modifier = Modifier.fillMaxWidth().height(236.dp),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(palette.frostedBarDivider))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.inputBg)
                                .padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            localizedTabs.forEachIndexed { idx, label ->
                                val sel = emojiPanelTab == idx
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (sel) palette.insetCardBg else Color.Transparent,
                                    shadowElevation = if (sel && !palette.isDark) 1.dp else 0.dp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { emojiPanelTab = idx },
                                ) {
                                    Text(
                                        text = label,
                                        color = if (sel) palette.primaryText else palette.secondaryText,
                                        fontSize = 12.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = palette.inputBg,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(onClick = onToggleRecordMode),
                        ) {
                            Text(
                                text = if (recordingState.mode == ComposerRecordMode.ROUND_VIDEO_NOTE) {
                                    if (strings.isEnglish) "Video Note" else "视频消息"
                                } else {
                                    if (strings.isEnglish) "Voice" else "语音模式"
                                },
                                color = palette.primaryAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                    when (emojiPanelTab) {
                        0 -> {
                            // 6-Category Searchable 120+ Emoji Picker
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(30.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(palette.inputBg)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TelegramIcon(TelegramGlyph.SEARCH, tint = palette.secondaryText, size = 13.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (emojiSearchQuery.isEmpty()) {
                                            Text(
                                                text = if (strings.isEnglish) "Search emojis…" else "搜索表情关键词…",
                                                color = palette.hintText,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        BasicTextField(
                                            value = emojiSearchQuery,
                                            onValueChange = { emojiSearchQuery = it },
                                            singleLine = true,
                                            textStyle = TextStyle(color = palette.primaryText, fontSize = 12.sp),
                                            cursorBrush = SolidColor(palette.searchCursorColor),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                            if (emojiSearchQuery.isBlank()) {
                                LazyRow(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(COMPOSER_EMOJI_CATEGORIES.indices.toList()) { idx ->
                                        val cat = COMPOSER_EMOJI_CATEGORIES[idx]
                                        val sel = emojiCategoryIdx == idx
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { emojiCategoryIdx = idx },
                                        ) {
                                            Text(
                                                text = "${cat.icon} ${if (strings.isEnglish) cat.labelEn else cat.labelZh}",
                                                color = if (sel) palette.selectedPillContent else palette.primaryText,
                                                fontSize = 11.sp,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            val visibleEmojis = remember(emojiCategoryIdx, emojiSearchQuery) {
                                filterComposerEmojis(emojiCategoryIdx, emojiSearchQuery)
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(8),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                items(visibleEmojis, key = { it.emoji }) { entry ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                val next = tfv.text + entry.emoji
                                                tfv = TextFieldValue(next, TextRange(next.length))
                                                onDraftChange(next)
                                            }
                                            .padding(4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(entry.emoji, fontSize = 21.sp)
                                    }
                                }
                            }
                        }

                        1 -> {
                            // Multi-Pack Sticker Tab Switcher (fixes stickerPacks.first() bug!)
                            if (stickerPacks.isEmpty()) {
                                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = if (strings.isEnglish) "No installed sticker packs." else "暂无已安装的贴纸包",
                                        color = palette.secondaryText,
                                        fontSize = 13.sp,
                                    )
                                }
                            } else {
                                val activePack = stickerPacks.firstOrNull { it.id == selectedStickerPackId }
                                    ?: stickerPacks.first()
                                if (stickerPacks.size > 1) {
                                    LazyRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        items(stickerPacks, key = { it.id }) { pack ->
                                            val sel = pack.id == activePack.id
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = if (sel) palette.selectedPillBackground else palette.inputBg,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable { selectedStickerPackId = pack.id }
                                                    .testTag("sticker-pack-tab-${pack.id}"),
                                            ) {
                                                Text(
                                                    text = pack.title,
                                                    color = if (sel) palette.selectedPillContent else palette.primaryText,
                                                    fontSize = 11.sp,
                                                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(5),
                                    contentPadding = PaddingValues(10.dp),
                                ) {
                                    items(activePack.stickers) { sticker ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (hapticsEnabled) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    onSendSticker(sticker, activePack.title)
                                                    showEmojiPanel = false
                                                }
                                                .padding(8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(sticker, fontSize = 30.sp)
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            if (gifCatalog.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().weight(1f).padding(20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (strings.isEnglish) "No GIF provider configured." else "暂未配置 GIF 动图库",
                                        color = palette.secondaryText,
                                        fontSize = 13.sp,
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(3),
                                    contentPadding = PaddingValues(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    items(gifCatalog, key = { it.id }) { gif ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = palette.modalBg,
                                            modifier = Modifier.clickable {
                                                onSendGif(gif)
                                                showEmojiPanel = false
                                            },
                                        ) {
                                            Text(
                                                text = gif.title,
                                                color = palette.primaryText,
                                                fontSize = 12.sp,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.padding(12.dp),
                                            )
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

// ============================================================================
// Hoisted Root-Level Attachment Sheet & Dialogs (Rendered inside TelegramChatScreen Root Box!)
// ============================================================================

@Composable
internal fun TelegramAttachmentRootOverlay(
    visible: Boolean,
    onDismiss: () -> Unit,
    onPickPhotoOrFile: () -> Unit,
    onOpenPollCreator: () -> Unit,
    onOpenContactDialog: () -> Unit,
    onRequestLocation: () -> Unit,
    onRequestQuickVoice: () -> Unit,
) {
    if (!visible) return
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current

    TelegramBottomSheet(visible = visible, onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("chat-root-attachment-sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (strings.isEnglish) "Share & Attach" else "发送附件与互动",
                color = palette.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AttachmentTile(
                    glyph = TelegramGlyph.MEDIA_PHOTO,
                    color = Color(0xFF007AFF),
                    label = if (strings.isEnglish) "Photo / File" else "照片/文件",
                    onClick = {
                        onDismiss()
                        onPickPhotoOrFile()
                    },
                )
                AttachmentTile(
                    glyph = TelegramGlyph.POLL_BARS,
                    color = Color(0xFFFF9500),
                    label = if (strings.isEnglish) "Poll" else "投票",
                    onClick = {
                        onDismiss()
                        onOpenPollCreator()
                    },
                )
                AttachmentTile(
                    glyph = TelegramGlyph.LOCATION_PIN,
                    color = Color(0xFF34C759),
                    label = if (strings.isEnglish) "Location" else "位置",
                    onClick = {
                        onDismiss()
                        onRequestLocation()
                    },
                )
                AttachmentTile(
                    glyph = TelegramGlyph.CONTACTS,
                    color = Color(0xFF5856D6),
                    label = if (strings.isEnglish) "Contact" else "联系人",
                    onClick = {
                        onDismiss()
                        onOpenContactDialog()
                    },
                )
                AttachmentTile(
                    glyph = TelegramGlyph.MIC,
                    color = Color(0xFFFF3B30),
                    label = if (strings.isEnglish) "Voice" else "语音",
                    onClick = {
                        onDismiss()
                        onRequestQuickVoice()
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun AttachmentTile(
    glyph: TelegramGlyph,
    color: Color,
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalTelegramPalette.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(color),
            contentAlignment = Alignment.Center,
        ) {
            TelegramIcon(glyph = glyph, tint = Color.White, size = 22.dp)
        }
        Spacer(Modifier.height(5.dp))
        Text(label, color = palette.primaryText, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
internal fun TelegramContactShareDialog(
    onDismiss: () -> Unit,
    onSendContact: (name: String, phone: String) -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var cName by remember { mutableStateOf("") }
    var cPhone by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = { Text(if (strings.isEnglish) "Share Contact" else "发送联系人名片") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = cName,
                    onValueChange = { cName = it },
                    label = { Text(if (strings.isEnglish) "Name" else "姓名") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText,
                        cursorColor = palette.searchCursorColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = cPhone,
                    onValueChange = { cPhone = it },
                    label = { Text(if (strings.isEnglish) "Phone Number" else "电话号码") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText,
                        cursorColor = palette.searchCursorColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                enabled = cName.isNotBlank() && cPhone.isNotBlank(),
                onClick = {
                    onSendContact(cName.trim(), cPhone.trim())
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
            ) {
                Text(if (strings.isEnglish) "Send" else "发送")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel, color = palette.topBarActionColor)
            }
        },
    )
}

@Composable
internal fun TelegramPollCreatorDialog(
    onDismiss: () -> Unit,
    onCreatePoll: (
        question: String,
        options: List<String>,
        isAnonymous: Boolean,
        multipleAnswers: Boolean,
        isQuiz: Boolean,
        correctIndex: Int,
        explanation: String?,
    ) -> Unit,
) {
    val palette = LocalTelegramPalette.current
    val strings = LocalAppleUiStrings.current
    var question by remember { mutableStateOf("") }
    var option1 by remember { mutableStateOf("") }
    var option2 by remember { mutableStateOf("") }
    var option3 by remember { mutableStateOf("") }
    var isAnonymous by remember { mutableStateOf(true) }
    var multipleAnswers by remember { mutableStateOf(false) }

    val options = listOf(option1.trim(), option2.trim(), option3.trim()).filter { it.isNotEmpty() }
    val canCreate = question.isNotBlank() && options.size >= 2

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.modalBg,
        titleContentColor = palette.primaryText,
        textContentColor = palette.primaryText,
        title = { Text(if (strings.isEnglish) "Create Poll" else "发起投票") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = palette.primaryText,
                    unfocusedTextColor = palette.primaryText,
                    cursorColor = palette.searchCursorColor,
                )
                OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    label = { Text(if (strings.isEnglish) "Question" else "问题") },
                    singleLine = true,
                    colors = colors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = option1,
                    onValueChange = { option1 = it },
                    label = { Text(if (strings.isEnglish) "Option 1" else "选项 1") },
                    singleLine = true,
                    colors = colors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = option2,
                    onValueChange = { option2 = it },
                    label = { Text(if (strings.isEnglish) "Option 2" else "选项 2") },
                    singleLine = true,
                    colors = colors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = option3,
                    onValueChange = { option3 = it },
                    label = { Text(if (strings.isEnglish) "Option 3 (optional)" else "选项 3（可选）") },
                    singleLine = true,
                    colors = colors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (strings.isEnglish) "Anonymous Voting" else "匿名投票",
                        color = palette.primaryText,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = isAnonymous, onCheckedChange = { isAnonymous = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (strings.isEnglish) "Multiple Answers" else "允许多选",
                        color = palette.primaryText,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = multipleAnswers, onCheckedChange = { multipleAnswers = it })
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canCreate,
                onClick = {
                    onCreatePoll(question.trim(), options, isAnonymous, multipleAnswers, false, 0, null)
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.primaryAccent, contentColor = Color.White),
            ) {
                Text(if (strings.isEnglish) "Create" else "发起")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.cancel, color = palette.topBarActionColor)
            }
        },
    )
}

/**
 * Fetches real device coordinates ONLY when fine or coarse location permission is granted and a real
 * last-known fix exists. NEVER fabricates Hangzhou/Shanghai fallback coordinates!
 */
@SuppressLint("MissingPermission")
internal fun fetchRealDeviceLocationOrNull(context: Context): Pair<Double, Double>? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
    for (p in providers) {
        val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
        if (loc != null && (loc.latitude != 0.0 || loc.longitude != 0.0)) {
            return loc.latitude to loc.longitude
        }
    }
    return null
}

@Composable
private fun ComposerLiveVuWaveform(
    bars: List<Int>,
    currentLevel: Int,
    barColor: Color,
    mutedColor: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.testTag("voice-recording-vu-waveform")) {
        val count = 24
        val slotW = size.width / count
        val barW = (slotW * 0.56f).coerceIn(2f, 5.dp.toPx())
        val recent = if (bars.size >= count) bars.takeLast(count) else List(count - bars.size) { 0 } + bars
        recent.forEachIndexed { idx, amp ->
            val effectiveAmp = if (idx == count - 1 && amp == 0 && currentLevel > 0) currentLevel else amp
            val norm = (effectiveAmp.coerceIn(0, 100) / 100f).coerceIn(0.08f, 1f)
            val barH = (size.height * norm).coerceAtLeast(3.dp.toPx())
            val x = idx * slotW + (slotW - barW) / 2f
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = if (effectiveAmp > 2) barColor else mutedColor.copy(alpha = 0.6f),
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}


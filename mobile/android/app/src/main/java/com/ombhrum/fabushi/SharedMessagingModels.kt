package com.ombhrum.fabushi

enum class ConversationKind(val wire: String, val label: String) {
    DIRECT("direct", "私聊"),
    GROUP("group", "群组"),
    CHANNEL("channel", "频道"),
    SAVED_MESSAGES("savedMessages", "收藏"),
    SECRET("secret", "加密聊天"),
}

data class ConversationParticipant(
    val actorId: String,
    val role: String,
    val joinedAtMs: Long,
)

data class ConversationSummary(
    val id: String,
    val title: String,
    val description: String,
    val ownerId: String? = null,
    val participants: List<ConversationParticipant> = emptyList(),
    val preview: String,
    val time: String,
    val badge: String,
    val kind: ConversationKind,
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isMuted: Boolean = false,
    val isArchived: Boolean = false,
    val lastMessageId: String? = null,
    val pinnedMessageIds: List<String> = emptyList(),
    val folderIds: List<String> = emptyList(),
    val markedUnread: Boolean = false,
)

data class ChatReaction(
    val reaction: String,
    val count: Int,
    val chosenByMe: Boolean,
)

data class ChatPollOption(
    val id: String,
    val text: String,
    val voterCount: Int,
    val chosen: Boolean,
)

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val text: String,
    val contentType: String = "text",
    val mediaFileName: String? = null,
    val mediaBlobId: String? = null,
    val mediaMimeType: String? = null,
    val mediaSizeBytes: Int = 0,
    val contactName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val pollQuestion: String? = null,
    val pollOptions: List<ChatPollOption> = emptyList(),
    val pollMultipleAnswers: Boolean = false,
    val outgoing: Boolean,
    val time: String,
    val replyToMessageId: String? = null,
    val forwardOrigin: String? = null,
    val reactions: List<ChatReaction> = emptyList(),
    val deliveryState: String = "sent",
    val edited: Boolean = false,
    val pinned: Boolean = false,
)

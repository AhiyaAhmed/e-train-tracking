package com.etrain.tracking.data.chat

data class ChatMessage(
    val messageId: String = "",
    val trainId: String = "",
    val uid: String = "",
    val authorName: String = "",
    val text: String = "",
    val createdAtMs: Long = 0L,
    val isMine: Boolean = false
) {
    companion object {
        const val MAX_TEXT_LENGTH = 500
        const val MIN_INTERVAL_MS = 3_000L
    }
}

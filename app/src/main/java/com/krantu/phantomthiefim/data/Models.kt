package com.krantu.phantomthiefim.data

import android.net.Uri

data class Contact(val name: String?, val photo: Uri?, val lookupKey: String?)

data class ThreadItem(
    val threadId: Long,
    val addresses: List<String>,
    val name: String,
    val photo: Uri?,
    val snippet: String,
    val date: Long,
    val read: Boolean,
    val pinned: Boolean,
    /** Search results only: what was searched for, and the message it was found in (null for a person). */
    val match: String? = null,
    val hitKey: String? = null,
) {
    val address: String get() = addresses.firstOrNull() ?: ""
    val isGroup: Boolean get() = addresses.size > 1
}

enum class Box { INBOX, SENT, OUTBOX, FAILED, QUEUED, DRAFT;
    val incoming get() = this == INBOX
}

data class Attachment(
    val uri: Uri,           // content://mms/part/<id> or a local file uri while sending
    val mime: String,
    val name: String?,
) {
    val isImage get() = mime.startsWith("image/")
    val isVideo get() = mime.startsWith("video/")
    val isAudio get() = mime.startsWith("audio/")
}

data class MessageItem(
    val id: Long,
    val isMms: Boolean,
    val threadId: Long,
    val address: String,          // sender for incoming, first recipient for outgoing
    val body: String?,
    val date: Long,
    val box: Box,
    val attachments: List<Attachment> = emptyList(),
    val delivered: Boolean = false,
    /** Reactions ("Loved", "Laughed at" ...) aimed at this message, folded in from later texts. */
    val reactions: List<Reaction> = emptyList(),
) {
    val incoming get() = box.incoming
    val key get() = (if (isMms) "m" else "s") + id
}

data class Reaction(val emoji: String, val fromMe: Boolean)

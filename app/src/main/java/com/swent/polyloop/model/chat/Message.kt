// Made with Claude.

package com.swent.polyloop.model.chat

import java.time.Instant

/** One message in a rental's conversation. */
data class Message(
    val id: String,
    val senderId: String,
    val text: String,
    val sentAt: Instant,
    val type: MessageType,
) {
  companion object {
    /** Longest message a user can send, in characters; `firestore.rules` refuses longer ones. */
    const val MAX_TEXT_LENGTH = 1_000
  }
}

enum class MessageType {
  /** Written by the lender or the borrower in the chat. */
  USER,
  /** Written by a Cloud Function, e.g. when the rental is accepted (later sprint). */
  SYSTEM,
}

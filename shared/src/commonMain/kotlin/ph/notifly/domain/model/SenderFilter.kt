package ph.notifly.domain.model

const val MAX_BLOCKED_SENDER_LABEL_LENGTH = 128

/** Exact sender-label key: trim outer whitespace and fold case without using the device locale. */
fun normalizeSenderLabel(label: String): String = label.trim().lowercase()

/** A notification is blocked when any sender exposed by its messaging metadata matches a saved label. */
fun notificationHasBlockedSender(senderLabels: List<String>, blockedSenderLabels: List<String>): Boolean {
    val blocked = blockedSenderLabels.asSequence().map(::normalizeSenderLabel).filter(String::isNotBlank).toSet()
    return senderLabels.any { normalizeSenderLabel(it).let { key -> key.isNotBlank() && key in blocked } }
}

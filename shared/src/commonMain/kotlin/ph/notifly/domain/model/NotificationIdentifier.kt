package ph.notifly.domain.model

/** Local notification provenance; never part of a sync payload. */
enum class IdentifierType(val label: String) {
    REFERENCE("Reference"), TRANSACTION("Transaction"), ORDER("Order")
}

data class NotificationIdentifier(val type: IdentifierType, val value: String)

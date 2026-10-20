package ph.notifly.domain.model

/** [freeTransfer] mirrors [Account.freeTransfer]: transfers out of the account carry no fee. */
data class CatalogAccount(val type: AccountType, val name: String, val primary: Boolean = false, val freeTransfer: Boolean = false)

/** A known app. No [accounts] means a recommended app: listening is suggested, nothing is created. */
data class CatalogApp(val packageName: String, val label: String, val accounts: List<CatalogAccount> = emptyList()) {
    val finance get() = accounts.isNotEmpty()
}

private fun String.nameKey() = trim().lowercase()

/**
 * Catalog accounts for [app] not yet present. A linked, unarchived account of the same type, or any account
 * with the same normalized name (the unique key), counts as present.
 */
fun missingAccounts(app: CatalogApp, existing: List<Account>): List<CatalogAccount> = app.accounts.filter { wanted ->
    existing.none { a ->
        a.name.nameKey() == wanted.name.nameKey() ||
            (!a.archived && a.type == wanted.type && app.packageName in a.linkedApps)
    }
}

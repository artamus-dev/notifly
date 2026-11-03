package ph.notifly.android

internal fun safeLaunchRoute(route: String?): String? = route?.takeIf {
    it in setOf("home", "transactions", "transactions?filter=review", "bills", "insights", "debts", "goals", "planner", "planner?tab=notes", "account-review", "log") ||
        (Regex("(?:bill|debt|goal|account|edit|draft)/[1-9][0-9]{0,18}").matches(it) && it.substringAfter('/').toLongOrNull() != null)
}

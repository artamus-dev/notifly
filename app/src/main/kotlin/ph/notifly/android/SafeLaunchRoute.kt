package ph.notifly.android

internal fun safeLaunchRoute(route: String?): String? = route?.takeIf {
    it in setOf("home", "transactions", "transactions?filter=review", "edit/0", "bills", "bill-review", "insights", "debts", "goals", "planner", "planner?tab=notes", "account-review", "log", "weekly-summary") ||
        Regex("weekly-summary\\?week=[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(it) ||
        (Regex("(?:bill|debt|goal|account|edit|draft)/[1-9][0-9]{0,18}").matches(it) && it.substringAfter('/').toLongOrNull() != null)
}

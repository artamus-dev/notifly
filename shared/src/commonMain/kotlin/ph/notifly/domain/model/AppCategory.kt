package ph.notifly.domain.model

/** Mappings apply only to live expense categories from allowed apps without financial accounts. */
fun List<AllowedApp>.mappedCategory(sourceApp: String?, type: TransactionType, categories: List<Category>,
    accountApps: Set<String> = emptySet()): Category? {
    if (type != TransactionType.EXPENSE || sourceApp in accountApps) return null
    val app = firstOrNull { it.packageName == sourceApp && it.listening && !it.finance } ?: return null
    return categories.firstOrNull { it.id == app.categoryId && !it.archived && it.type == type }
}

/** Suggestions are local hints; accepting one is the only way to create a mapping. */
fun AllowedApp.suggestedCategory(): String? {
    if (finance) return null
    val name = label.lowercase()
    return when {
        listOf("food", "restaurant", "pizza").any { it in name } -> "Food"
        listOf("clothing", "fashion", "zalora", "shein", "uniqlo").any { it in name } -> "Clothing"
        listOf("delivery", "courier", "lalamove").any { it in name } -> "Delivery"
        listOf("shopping", "shopee", "lazada", "marketplace").any { it in name } -> "Shopping"
        else -> null
    }
}

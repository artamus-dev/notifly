package ph.notifly.domain.model

/** Mappings apply only to live expense categories from allowed apps without financial accounts. */
fun List<AllowedApp>.mappedCategory(sourceApp: String?, type: TransactionType, categories: List<Category>,
    accountApps: Set<String> = emptySet()): Category? {
    if (type != TransactionType.EXPENSE || sourceApp in accountApps) return null
    val app = firstOrNull { it.packageName == sourceApp && it.listening && !it.finance } ?: return null
    return categories.firstOrNull { it.id == app.categoryId && !it.archived && it.type == type }
}

/**
 * Known PH apps, keyed by package name (labels are localized). Android exposes no Play Store category to apps,
 * and its own categories fit none of these four, so unknown apps get no suggestion rather than a wrong one.
 */
private val curatedCategories = mapOf(
    "com.shopee.ph" to "Shopping",
    "com.lazada.android" to "Shopping",
    "com.global.foodpanda.android" to "Food",
    "hk.easyvan.app.client" to "Delivery",
    "com.zalora.android" to "Clothing",
    "com.zzkko" to "Clothing",
    "com.uniqlo.ph.catalogue" to "Clothing",
    "com.hm.goe" to "Clothing",
)

/** Suggestions are local hints; accepting one is the only way to create a mapping. */
fun AllowedApp.suggestedCategory(): String? = if (finance) null else curatedCategories[packageName]

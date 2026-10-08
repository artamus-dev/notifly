package ph.notifly.data.share

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.time.Instant
import ph.notifly.domain.source.SharedImageMeta

/** A bank or wallet: the names it appears under in app labels and receipt text. */
data class ShareBrand(val name: String, val aliases: List<String> = emptyList()) {
    val labels: List<String> get() = listOf(name) + aliases
}

/** A filename shape. [brand] is null when the shape carries the app label itself (Samsung screenshots). */
data class ShareFileRule(val pattern: Regex, val brand: String?, val time: (MatchResult, TimeZone) -> Instant?)

/**
 * Source-app signals as data; adding a bank is one row. Unknown beats wrong, so a package
 * is taken only when every signal that speaks agrees.
 */
object ShareSourceRules {
    val brands = listOf(
        ShareBrand("BPI", listOf("BPI Mobile")),
        ShareBrand("GCash"),
        ShareBrand("Maya", listOf("PayMaya")),
        ShareBrand("MariBank", listOf("Mari Bank")),
        ShareBrand("UnionBank", listOf("UnionBank Online", "Union Bank")),
    )

    /** Providers that only relay files; they say nothing about which app made the image. */
    val relayProviders = setOf(
        "com.android.providers.media", "com.android.providers.media.module", "com.google.android.apps.photos",
        "com.google.android.documentsui", "com.android.documentsui", "com.android.externalstorage",
        "com.sec.android.gallery3d", "com.samsung.android.app.sharelive", "com.google.android.apps.nbu.files",
    )

    val fileRules = listOf(
        ShareFileRule(Regex("""^BPI_Saved_(\d{2})(\d{2})(\d{4})"""), "BPI") { m, zone ->
            val (month, day, year) = m.destructured
            runCatching { LocalDate(year.toInt(), month.toInt(), day.toInt()).atTime(23, 59, 59).toInstant(zone) }.getOrNull()
        },
        ShareFileRule(Regex("""^paymaya_(\d{13})"""), "Maya") { m, _ ->
            m.groupValues[1].toLongOrNull()?.let { Instant.fromEpochMilliseconds(it) }
        },
        ShareFileRule(Regex("""^Screenshot_(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})(\d{2})_(.+?)(?:\.\w+)?$"""), null) { m, zone ->
            val (y, mo, d, h, mi, s) = m.destructured
            runCatching { LocalDateTime(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt(), s.toInt()).toInstant(zone) }.getOrNull()
        },
    )

    /** The app label named by a Samsung-style screenshot filename, else null. */
    private fun screenshotLabel(name: String): String? =
        fileRules.last().pattern.find(name)?.groupValues?.get(7)

    /** Upper bound on when the image was made, from the filename shape alone. */
    fun fileNameTime(displayName: String?, zone: TimeZone): Instant? {
        val name = displayName ?: return null
        return fileRules.firstNotNullOfOrNull { rule -> rule.pattern.find(name)?.let { rule.time(it, zone) } }
    }

    /**
     * The package that made the image, or null. [installed] maps lower-case app labels to packages;
     * [ownPackage] is Notifly's own, never a source.
     */
    fun decide(meta: SharedImageMeta, text: String, installed: Map<String, String>, ownPackage: String): String? {
        val signals = mutableListOf<String?>()
        meta.providerPackage?.takeIf { it != ownPackage && it !in relayProviders }?.let { signals += it }
        meta.displayName?.let { name ->
            val brand = fileRules.firstNotNullOfOrNull { rule -> rule.pattern.find(name)?.let { rule.brand } }
            val labels = brand?.let { named -> brands.first { it.name == named }.labels } ?: screenshotLabel(name)?.let { listOf(it) }
            labels?.let { signals += packageFor(it, installed) }
        }
        val named = brands.filter { brand -> brand.labels.any { mentions(text, it) } }
        if (named.size == 1) signals += packageFor(named.single().labels, installed)
        // A signal that spoke but resolved to no installed app is not a contradiction, only silence.
        val source = signals.filterNotNull().distinct().singleOrNull() ?: return null
        val referrer = meta.referrerPackage?.takeIf { it != ownPackage && it !in relayProviders && it in installed.values }
        return source.takeIf { referrer == null || referrer == it }
    }

    private fun packageFor(labels: List<String>, installed: Map<String, String>): String? =
        labels.firstNotNullOfOrNull { installed[it.lowercase()] }

    private fun mentions(text: String, label: String) =
        Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(label)}(?![\\p{L}\\p{N}])").containsMatchIn(text)
}

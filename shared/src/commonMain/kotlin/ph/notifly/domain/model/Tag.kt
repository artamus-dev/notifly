package ph.notifly.domain.model

/** A person's own grouping across categories, such as a trip or a project. Tagging never changes money or review status. */
data class Tag(val id: Long, val name: String)

const val MAX_TAG_NAME = 40
/** Separates tag names in a CSV cell, so a name can't contain it. */
const val TAG_SEPARATOR = '|'

/** Tag names are unique ignoring case. */
fun tagKey(name: String) = name.trim().lowercase()

/** The trimmed name, or [IllegalArgumentException] with text that never echoes the name. */
fun validTagName(name: String): String {
    val clean = name.trim()
    require(clean.isNotEmpty() && clean.length <= MAX_TAG_NAME) { "Name the tag in 1 to $MAX_TAG_NAME characters." }
    require(TAG_SEPARATOR !in clean) { "Tag names can't contain “$TAG_SEPARATOR”." }
    return clean
}

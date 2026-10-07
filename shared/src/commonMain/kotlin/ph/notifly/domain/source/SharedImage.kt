package ph.notifly.domain.source

/** One recognised text line. Coordinates are bitmap pixels; [confidence] is 0–1. */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float,
)

/**
 * What the sender's side of a share reveals. Every field may be missing or false.
 * [imageTimeMillis] is "at or before" evidence, never the payment time itself.
 */
data class SharedImageMeta(
    val displayName: String? = null,
    val providerPackage: String? = null,
    val imageTimeMillis: Long? = null,
)

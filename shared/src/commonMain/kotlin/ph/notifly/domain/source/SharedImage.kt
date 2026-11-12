package ph.notifly.domain.source

/** One recognized text line. Coordinates are bitmap pixels; [confidence] is 0–1. */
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
 * [referrerPackage] is the sender's claim and can be forged, so it may veto a source but never name one.
 */
data class SharedImageMeta(
    val displayName: String? = null,
    val providerPackage: String? = null,
    val referrerPackage: String? = null,
    val imageTimeMillis: Long? = null,
)

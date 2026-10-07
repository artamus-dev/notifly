package ph.notifly.domain.source

/** Second capture seam, beside [TransactionSource]: one shared image, read on the device. */
interface SharedImageSource {
    /** Reads the image at [uri], recognises its text and records the result. Nothing is kept of the image. */
    suspend fun import(uri: String): SharedImageResult
}

sealed interface SharedImageResult {
    /** A draft now awaits review. */
    data object Drafted : SharedImageResult
    /** Text was read but no transaction came out; the log holds the entry. */
    data object Unrecognized : SharedImageResult
    /** Nothing was recorded; [message] is shown to the user. */
    data class Rejected(val message: String) : SharedImageResult
}

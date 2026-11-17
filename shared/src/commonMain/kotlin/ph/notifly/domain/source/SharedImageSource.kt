package ph.notifly.domain.source

/** Second capture seam, beside [TransactionSource]: one shared image, read on the device. */
interface SharedImageSource {
    /**
     * Reads the image at [uri], recognizes its text and records the result. Nothing of the image is written to storage; a loan image stays in memory for its review only.
     * [referrerPackage] is the sender's unverified claim; see [SharedImageMeta.referrerPackage].
     */
    suspend fun import(uri: String, referrerPackage: String? = null): SharedImageResult
}

sealed interface SharedImageResult {
    /**
     * Loan terms stay unsaved; explicitly paid amounts may also create unconfirmed payment drafts.
     * [imageHandle] names the image held in memory for this review only; it is never written to storage.
     */
    data class Loan(val draft: ph.notifly.domain.model.LoanDraft, val paidPaymentDrafts: Int = 0,
                    val imageHandle: String? = null) : SharedImageResult
    /** A draft now awaits review; [needsAccount] when it waits for an account before it is a transaction. */
    data class Drafted(val needsAccount: Boolean) : SharedImageResult
    /** Text was read but no transaction came out; the log holds the entry. */
    data object Unrecognized : SharedImageResult
    /** Nothing was recorded; [message] is shown to the user. */
    data class Rejected(val message: String) : SharedImageResult
}

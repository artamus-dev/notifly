package ph.notifly.data.share

/** The optional, user-initiated download of the more accurate text recognition model. */
interface AccurateOcrModel {
    /** Fetches and verifies the model, reporting 0–100. False on any failure; a partial file is never kept. */
    suspend fun download(onProgress: (Int) -> Unit): Boolean

    /** Removes the downloaded model; recognition falls back to the bundled one. */
    suspend fun delete()
}

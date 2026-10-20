package ph.notifly.domain.diagnostics

enum class ErrorSite { NOTIFICATION_CAPTURE, CAPTURE_MAINTENANCE, SCREEN_MODEL, UNDO, INSTALLED_APPS }

interface ErrorReporter {
    fun report(throwable: Throwable, site: ErrorSite)
    /** True means Sentry accepted the report for delivery, not that the server received it. */
    suspend fun reportBug(comments: String): Boolean = false
    object None : ErrorReporter {
        override fun report(throwable: Throwable, site: ErrorSite) = Unit
    }
}

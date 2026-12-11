package io.github.tieo.taghistory.server

/**
 * Decides which sync failures reach error tracking. A failure to reach Apple
 * at all (DNS, connect timeout) is what a short outage of the house's internet
 * looks like, and the sync retries it within minutes; it is reported once it
 * held for [rounds] rounds in a row, and once per such streak. Every other
 * failure is reported at once.
 */
class SyncFailureGate(
    private val rounds: Int = 3,
    private val report: (ErrorReports.Report) -> Unit = ErrorReports::report,
) {
    private var held: ErrorReports.Report? = null
    private var streak = 0
    private var reported = false

    /** A failure [io.github.tieo.taghistory.sync.SyncLog] recorded. */
    @Synchronized
    fun failure(message: String, details: Map<String, String>) {
        val failure = ErrorReports.Report(message, "server", details)
        if (details["error_class"] in NETWORK_ERRORS) held = failure else report(failure)
    }

    /** A sync round ended; [failed] when it has to be retried. */
    @Synchronized
    fun roundEnded(failed: Boolean) {
        val failure = held
        held = null
        if (!failed || failure == null) {
            streak = 0
            reported = false
            return
        }
        streak++
        if (streak >= rounds && !reported) {
            reported = true
            report(failure.copy(details = failure.details + ("roundsInARow" to streak.toString())))
        }
    }

    companion object {
        val NETWORK_ERRORS = setOf(
            "ConnectTimeoutException",
            "SocketTimeoutException",
            "HttpRequestTimeoutException",
            "UnresolvedAddressException",
            "UnknownHostException",
            "ConnectException",
            "NoRouteToHostException",
        )
    }
}

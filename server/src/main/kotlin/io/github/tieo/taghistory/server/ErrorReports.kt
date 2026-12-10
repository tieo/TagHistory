package io.github.tieo.taghistory.server

import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Message
import org.slf4j.LoggerFactory
import java.io.File
import kotlin.concurrent.Volatile

/**
 * The server's error tracking: GlitchTip, reached with the Sentry SDK. The
 * DSN comes from a file the service unit hands over; without one, failures
 * stay in the journal only. Everything goes through [transport], which tests
 * replace to see what would be sent.
 */
object ErrorReports {
    data class Report(
        val message: String,
        /** `server`, or the platform of the client that sent it. */
        val source: String,
        val details: Map<String, String> = emptyMap(),
        val error: Throwable? = null,
    )

    private val log = LoggerFactory.getLogger(ErrorReports::class.java)

    @Volatile
    var transport: (Report) -> Unit = {}

    /** Starts sending to GlitchTip when [dsnFile] holds a DSN; returns whether it does. */
    fun start(dsnFile: File?, release: String?): Boolean {
        val dsn = dsnFile?.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        if (dsn == null) {
            log.warn("No GlitchTip DSN at ${dsnFile ?: "TAGHISTORY_GLITCHTIP_DSN_FILE (unset)"}, failures stay in the journal")
            return false
        }
        Sentry.init { options ->
            options.dsn = dsn
            options.release = release
            options.environment = "production"
        }
        transport = ::send
        return true
    }

    fun report(report: Report) {
        try {
            transport(report)
        } catch (e: Throwable) {
            log.warn("Error report not sent: ${e.message}")
        }
    }

    private fun send(report: Report) {
        val event = SentryEvent(report.error).apply {
            level = SentryLevel.ERROR
            message = Message().apply { formatted = report.message }
            setTag("source", report.source)
            for ((key, value) in report.details) setExtra(key, value)
        }
        Sentry.captureEvent(event)
    }
}

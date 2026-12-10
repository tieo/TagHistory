package io.github.tieo.taghistory.sync

import kotlin.concurrent.Volatile

/**
 * Sync activity logger. One log, read it with `adb logcat | grep TagHistory`.
 *
 * IMPORTANT: do NOT println() here. On many Android builds System.out is
 * NOT routed to logcat — it was silently dropped on the user's Pixel, so
 * snackbars showed errors (e.g. HTTP 503) that never appeared in
 * `adb logcat`. Instead the platform installs a real [sink] at startup:
 * Android wires android.util.Log, which always lands in logcat. Default
 * sink stays println for desktop/test/wasm where stdout IS the log.
 */
class SyncEvent {
    enum class Kind { START, RUNG_OK, RUNG_FAIL, REFRESH_DONE, INFO }
}

object SyncLog {
    /**
     * Platform log sink. Android sets this to android.util.Log.i in
     * Application.onCreate so every record lands in logcat. Volatile so the
     * startup write is visible to the background worker thread.
     */
    @Volatile
    var sink: (String) -> Unit = { println(it) }

    /**
     * Receives every [SyncEvent.Kind.RUNG_FAIL] record, so failures reach
     * error tracking and not only the device log: the server sends them to
     * GlitchTip, the clients send them to the server. A sink that throws
     * never fails the code that logged.
     */
    @Volatile
    var failureSink: ((message: String, details: Map<String, String>) -> Unit)? = null

    fun record(kind: SyncEvent.Kind, message: String, details: Map<String, String> = emptyMap()) {
        val detail = if (details.isEmpty()) {
            ""
        } else {
            " " + details.entries.joinToString(" ") { "${it.key}=${it.value}" }
        }
        sink("[SyncLog] $kind: $message$detail")
        if (kind == SyncEvent.Kind.RUNG_FAIL) {
            failureSink?.let { report ->
                try {
                    report(message, details)
                } catch (e: Throwable) {
                    sink("[SyncLog] failure sink failed: ${e::class.simpleName}: ${e.message}")
                }
            }
        }
    }
}

package io.github.tieo.taghistory.server

import io.github.tieo.taghistory.sync.SyncLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Passes a client's failures to the sync server, which hands them to its
 * error tracking: the clients cannot reach that themselves. A failure waits
 * while no server is connected or the server does not take it, and goes
 * with the next one; the same message waiting twice is sent once with its
 * count. A failed send is only logged, never reported, since that report
 * could only go the same way.
 */
class ClientFailureReporter(
    private val platform: String,
    private val appVersion: String?,
    private val client: () -> ServerClient?,
    private val scope: CoroutineScope,
) {
    private val lock = Mutex()
    private val pending = LinkedHashMap<String, ClientFailure>()

    /** Makes every failure [SyncLog] records go to the server. */
    fun install() {
        SyncLog.failureSink = { message, details -> report(message, details) }
    }

    fun report(message: String, details: Map<String, String> = emptyMap()) {
        scope.launch {
            lock.withLock {
                val waiting = pending[message]
                pending[message] = waiting?.copy(count = waiting.count + 1, details = details)
                    ?: ClientFailure(platform, message.take(MAX_MESSAGE), details, appVersion = appVersion)
                while (pending.size > MAX_PENDING) pending.remove(pending.keys.first())
                send()
            }
        }
    }

    /** Sends what waits, oldest first, and stops at the first refusal. */
    private suspend fun send() {
        val server = try {
            client()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        } ?: return
        for ((message, failure) in pending.entries.toList()) {
            try {
                server.reportFailure(failure)
                pending.remove(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                SyncLog.sink("[SyncLog] failure report not sent, ${pending.size} waiting: ${e.message ?: e::class.simpleName}")
                return
            }
        }
    }

    companion object {
        const val MAX_PENDING = 50
        const val MAX_MESSAGE = 2_000
    }
}

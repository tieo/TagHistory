package io.github.tieo.taghistory.server

import io.github.tieo.taghistory.sync.SyncEvent
import io.github.tieo.taghistory.sync.SyncLog
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClientFailureTest {
    private val sent = Collections.synchronizedList(mutableListOf<ErrorReports.Report>())

    init {
        ErrorReports.transport = { sent += it }
    }

    @AfterTest
    fun reset() {
        ErrorReports.transport = {}
        SyncLog.failureSink = null
    }

    private suspend fun Job.settle() = children.toList().joinAll()

    @Test
    fun a_failure_the_app_logs_reaches_the_servers_error_tracking() = testApplication {
        val f = ServerFixture()
        application { tagHistoryModule(f.server, webDir = null) }
        val job = Job()
        val server = ServerClient("", createClient { })
        ClientFailureReporter("android", "1.2", { server }, CoroutineScope(Dispatchers.Default + job)).install()

        SyncLog.record(SyncEvent.Kind.RUNG_FAIL, "acsnservice/fetch HTTP 401", mapOf("window" to "24"))
        SyncLog.record(SyncEvent.Kind.INFO, "Sync server: sent 3 new, received 0 new reports")
        job.settle()

        val report = sent.single()
        assertEquals("acsnservice/fetch HTTP 401", report.message)
        assertEquals("android", report.source)
        assertEquals("24", report.details["window"])
        assertEquals("1.2", report.details["appVersion"])
    }

    @Test
    fun failures_wait_while_no_server_is_connected_and_go_with_the_next_one() = testApplication {
        val f = ServerFixture()
        application { tagHistoryModule(f.server, webDir = null) }
        val job = Job()
        var connected: ServerClient? = null
        val reporter = ClientFailureReporter("web", null, { connected }, CoroutineScope(Dispatchers.Default + job))

        reporter.report("Sync server failed: timeout")
        reporter.report("Sync server failed: timeout")
        job.settle()
        assertTrue(sent.isEmpty())

        connected = ServerClient("", createClient { })
        reporter.report("Map failed to load")
        job.settle()

        assertEquals(listOf("Sync server failed: timeout", "Map failed to load"), sent.map { it.message })
        assertEquals("2", sent.first().details["count"])
    }
}

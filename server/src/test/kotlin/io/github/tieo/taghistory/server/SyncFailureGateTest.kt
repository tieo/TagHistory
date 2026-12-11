package io.github.tieo.taghistory.server

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncFailureGateTest {
    private val sent = mutableListOf<ErrorReports.Report>()
    private val gate = SyncFailureGate(rounds = 3) { sent += it }

    private fun networkRound() {
        gate.failure("Background sync failed: UnresolvedAddressException: null", mapOf("error_class" to "UnresolvedAddressException"))
        gate.roundEnded(failed = true)
    }

    @Test
    fun a_short_outage_the_retry_outlasts_reports_nothing() {
        networkRound()
        networkRound()
        gate.roundEnded(failed = false)
        networkRound()
        assertEquals(emptyList(), sent)
    }

    @Test
    fun an_outage_that_holds_is_reported_once() {
        repeat(5) { networkRound() }
        assertEquals(listOf("3"), sent.map { it.details["roundsInARow"] })
        gate.roundEnded(failed = false)
        repeat(3) { networkRound() }
        assertEquals(2, sent.size)
    }

    @Test
    fun any_other_failure_is_reported_at_once() {
        gate.failure("acsnservice/fetch HTTP 401", emptyMap())
        assertEquals(listOf("acsnservice/fetch HTTP 401"), sent.map { it.message })
    }
}

package io.github.tieo.taghistory.apple.gsa

import io.github.tieo.taghistory.anisette.FakeAnisetteProvider
import io.github.tieo.taghistory.apple.account.AppleLoginServiceTest.StubHttp
import io.github.tieo.taghistory.apple.anisette.AnisetteClient
import io.github.tieo.taghistory.apple.http.HttpRequest
import io.github.tieo.taghistory.apple.http.HttpResponse
import io.github.tieo.taghistory.apple.plist.PlistValue
import io.github.tieo.taghistory.apple.plist.XmlPlist
import io.github.tieo.taghistory.apple.plist.plistDictOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SignInProbeTest {

    private fun client(answer: (HttpRequest) -> HttpResponse): Pair<GsaClient, StubHttp> {
        val http = StubHttp(mutableListOf({ _: HttpRequest -> true } to answer))
        val anisette = AnisetteClient(provider = FakeAnisetteProvider(), clockMillis = { 1714000000000 })
        return GsaClient(http, anisette) to http
    }

    private fun probe(answer: (HttpRequest) -> HttpResponse): Pair<SignInProbe, StubHttp> {
        val (gsa, http) = client(answer)
        return SignInProbe(gsa) to http
    }

    private val edgeRefusal = HttpResponse(
        503,
        mapOf("Content-Type" to "text/html"),
        "<html><head><title>503 Service Temporarily Unavailable</title></head></html>".encodeToByteArray(),
    )

    private val unknownAccount = HttpResponse(
        200,
        mapOf("Content-Type" to "text/x-xml-plist"),
        XmlPlist.encode(
            plistDictOf(
                "Response" to plistDictOf(
                    "Status" to plistDictOf("ec" to PlistValue.Int64(-20101L), "em" to PlistValue.Str("Your Apple ID or password was incorrect.")),
                ),
            ),
        ),
    )

    @Test
    fun an_error_page_from_apples_edge_reads_as_refused() = runTest {
        val (probe, http) = probe { edgeRefusal }
        val result = assertIs<SignInProbe.Result.Refused>(probe.run())
        assertTrue("503" in result.detail, result.detail)
        assertEquals(2, http.received.size)
    }

    @Test
    fun an_init_probe_recovers_from_one_503() = runTest {
        val responses = listOf(edgeRefusal, unknownAccount).iterator()
        val (probe, http) = probe { responses.next() }
        assertEquals(SignInProbe.Result.Answered, probe.run())
        assertEquals(2, http.received.size)
        assertEquals(http.received[0], http.received[1])
    }

    @Test
    fun an_init_probe_does_not_retry_before_retry_after() = runTest {
        val (probe, http) = probe { HttpResponse(503, mapOf("Retry-After" to "120"), byteArrayOf()) }
        assertIs<SignInProbe.Result.Refused>(probe.run())
        assertEquals(1, http.received.size)
    }

    @Test
    fun a_completion_request_is_not_replayed_after_503() = runTest {
        val (gsa, http) = client { edgeRefusal }
        assertFailsWith<GsaRequestException> { gsa.request(mapOf("o" to "complete")) }
        assertEquals(1, http.received.size)
    }

    @Test
    fun a_grand_slam_answer_for_the_unknown_account_reads_as_answered() = runTest {
        val (probe, http) = probe { unknownAccount }
        assertEquals(SignInProbe.Result.Answered, probe.run())
        // The probe is the first step of a real sign in, for an account that
        // does not exist, so it never touches the user's Apple ID.
        val body = http.received.single().body!!.decodeToString()
        assertTrue("<string>init</string>" in body, body)
        assertTrue(SignInProbe.PROBE_ACCOUNT in body, body)
    }

    @Test
    fun a_line_is_written_only_when_the_answer_changes() {
        val refused = SignInProbe.Result.Refused("HTTP 503 Service Temporarily Unavailable")
        val answered = SignInProbe.Result.Answered
        assertNull(SignInProbe.changeLine(null, answered), "a first answer that works says nothing")
        assertNotNull(SignInProbe.changeLine(null, refused), "a first refusal is reported")
        assertNotNull(SignInProbe.changeLine(answered, refused))
        assertNull(SignInProbe.changeLine(refused, refused), "a refusal is reported once, not every round")
        assertNotNull(SignInProbe.changeLine(refused, answered), "the recovery is reported")
        assertNull(SignInProbe.changeLine(answered, answered))
    }
}

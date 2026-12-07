package io.github.tieo.taghistory.apple.gsa

import io.github.tieo.taghistory.apple.crypto.Srp6aGsa
import kotlinx.coroutines.CancellationException

/**
 * Sends the first step of a sign in, for an account that does not exist,
 * with exactly the headers a real sign in sends. Grand Slam answers that
 * with a plist saying the account is unknown; Apple's edge answers with an
 * error page when it refuses this client (a header it no longer accepts),
 * which would otherwise only show the next time someone signs in.
 */
class SignInProbe(private val gsa: GsaClient) {

    sealed interface Result {
        /** Grand Slam answered: a sign in gets through to Apple. */
        data object Answered : Result

        /** Apple's edge refused the request before Grand Slam saw it. */
        data class Refused(val detail: String) : Result

        /** The request did not get an answer at all (network, DNS, TLS). */
        data class Failed(val detail: String) : Result
    }

    suspend fun run(): Result = try {
        gsa.request(
            mapOf(
                "A2k" to Srp6aGsa(PROBE_ACCOUNT).startAuthentication(),
                "u" to PROBE_ACCOUNT,
                "ps" to listOf("s2k", "s2k_fo"),
                "o" to "init",
            ),
        )
        Result.Answered
    } catch (e: CancellationException) {
        throw e
    } catch (e: GsaRequestException) {
        Result.Refused(e.message ?: "no detail")
    } catch (e: Throwable) {
        Result.Failed("${e::class.simpleName}: ${e.message}")
    }

    companion object {
        /** An address under the reserved example.com domain, so no real account. */
        const val PROBE_ACCOUNT = "taghistory-probe@example.com"

        /**
         * The line to report when the outcome changed kind since the last
         * round, or null: a refusal is reported once, not every round, and a
         * first round that gets through says nothing.
         */
        fun changeLine(previous: Result?, current: Result): String? {
            if (previous != null && previous::class == current::class) return null
            return when (current) {
                Result.Answered -> if (previous == null) null else "Apple sign-in server answers this client again"
                is Result.Refused -> "Apple sign-in server refuses this client, sign in will fail: ${current.detail}"
                is Result.Failed -> "Apple sign-in server unreachable: ${current.detail}"
            }
        }
    }
}

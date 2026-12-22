package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsType
import com.ghadd.core.model.DnsServerUrl
import com.ghadd.core.model.DnsServerUrlCheck
import com.ghadd.core.model.DnsServerUrlProblem
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.io.IOException

/** Why the test lookup failed (decision 0048). */
enum class DnsServerCheckFailure {
    /** No answer within [DnsServerCheck.TIMEOUT_MILLIS]: no connection, an unknown name, a TLS error or a timeout. */
    NO_ANSWER,

    /** The server answered, but not with DNS: often a wrong path. */
    NOT_DNS,

    /** The server answered the lookup with an error, such as REFUSED. */
    REFUSED,
}

sealed interface DnsServerCheckResult {
    /** [url] is the address in its normal form, ready to store. */
    data class Ok(
        val url: String,
    ) : DnsServerCheckResult

    data class BadAddress(
        val problem: DnsServerUrlProblem,
    ) : DnsServerCheckResult

    data class Failed(
        val failure: DnsServerCheckFailure,
    ) : DnsServerCheckResult
}

/**
 * Checks a DNS server address before the app saves it (decision 0048): a valid `https://` address,
 * then one `A` lookup of [TEST_NAME] within [TIMEOUT_MILLIS]. The server's host is resolved over the
 * default DoH servers, as in the tunnel. Runs from the app, which is outside the VPN.
 */
class DnsServerCheck internal constructor(
    private val upstreamFor: (String) -> DnsUpstream?,
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
) {
    constructor(base: OkHttpClient) : this({ url ->
        val bootstrap = DohUpstream.create(base, DohEndpoints.DEFAULT, DnsStats())
        UpstreamSelector.serverFor(base, bootstrap, url)
    })

    /**
     * An address with no protocol gets `https://` ([DnsServerUrl]). One with no path gets
     * [DEFAULT_PATH] added and is checked again. If that fails too, the answer is the missing-path
     * problem. A protocol or path the user typed is never changed.
     */
    suspend fun check(input: String): DnsServerCheckResult {
        val result = checkAddress(input)
        if (result != DnsServerCheckResult.BadAddress(DnsServerUrlProblem.NO_PATH)) return result
        val withPath = checkAddress(input.trim().removeSuffix("{?dns}").trimEnd('/') + DEFAULT_PATH)
        return if (withPath is DnsServerCheckResult.Ok) withPath else result
    }

    private suspend fun checkAddress(input: String): DnsServerCheckResult {
        val server =
            when (val checked = DnsServerUrl.check(input)) {
                is DnsServerUrlCheck.Invalid -> return DnsServerCheckResult.BadAddress(checked.problem)
                is DnsServerUrlCheck.Valid -> checked.server
            }
        val upstream = upstreamFor(server.url) ?: return DnsServerCheckResult.BadAddress(DnsServerUrlProblem.INVALID)
        val question = DnsQuestion(TEST_NAME, DnsType.A)
        val bytes =
            try {
                withTimeout(timeoutMillis) { upstream.exchange(DnsMessage(0, DnsFlags.RD, listOf(question)).toByteArray()) }
            } catch (_: TimeoutCancellationException) {
                return failed(DnsServerCheckFailure.NO_ANSWER)
            } catch (_: NotDnsAnswerException) {
                return failed(DnsServerCheckFailure.NOT_DNS)
            } catch (_: IOException) {
                return failed(DnsServerCheckFailure.NO_ANSWER)
            }
        val answer = DnsMessage.parse(bytes)
        if (answer == null || !answer.isResponse || answer.questions.singleOrNull()?.type != DnsType.A) {
            return failed(DnsServerCheckFailure.NOT_DNS)
        }
        if (answer.rcode != DnsRcode.NOERROR && answer.rcode != DnsRcode.NXDOMAIN) return failed(DnsServerCheckFailure.REFUSED)
        return DnsServerCheckResult.Ok(server.url)
    }

    private fun failed(failure: DnsServerCheckFailure) = DnsServerCheckResult.Failed(failure)

    companion object {
        /** A neutral name that every resolver answers. */
        const val TEST_NAME = "example.com"
        const val DEFAULT_PATH = "/dns-query"
        const val TIMEOUT_MILLIS = 4_000L
    }
}

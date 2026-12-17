package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.RecordData
import com.ghadd.core.model.DnsServerUrl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * The user's own DoH server (decision 0048). It gets each query alone, never raced against the
 * default servers: a race would undo what it filters. When it fails, [fallback] answers that query
 * as a stand-in, so the internet keeps working.
 *
 * After [FAILURES_TO_REST] failures in a row the server rests for [REST_NANOS]: queries go straight
 * to [fallback], and then one query at a time checks whether the server is back. [onFailingChanged]
 * reports the rest, so the app can say so.
 */
internal class UserServerUpstream(
    private val server: DnsUpstream,
    private val fallback: DnsUpstream,
    private val stats: DnsStats,
    private val ticker: () -> Long = System::nanoTime,
    private val onFailingChanged: (Boolean) -> Unit = {},
) : DnsUpstream {
    private var failuresInARow = 0
    private var restUntil: Long? = null
    private var probing = false

    /** True while the server rests after failures in a row. */
    @Volatile var failing = false
        private set

    override suspend fun exchange(query: ByteArray): ByteArray = answer(query).bytes

    override suspend fun answer(query: ByteArray): UpstreamAnswer {
        val route = route()
        if (route == Route.SKIP) return standIn(query, timeout = false)
        val started = ticker()
        try {
            val bytes = server.exchange(query)
            if (DnsMessage.parse(bytes) == null) throw NotDnsAnswerException("Not a DNS message")
            onSuccess()
            stats.onUserServerAnswer((ticker() - started) / NANOS_PER_MILLI)
            return UpstreamAnswer(bytes)
        } catch (e: IOException) {
            onFailure()
            return standIn(query, timeout = e is InterruptedIOException)
        } finally {
            if (route == Route.PROBE) endProbe()
        }
    }

    private suspend fun standIn(
        query: ByteArray,
        timeout: Boolean,
    ): UpstreamAnswer {
        stats.onUserServerFallback(timeout)
        return UpstreamAnswer(fallback.exchange(query), standIn = true)
    }

    private enum class Route { ASK, PROBE, SKIP }

    @Synchronized
    private fun route(): Route {
        val until = restUntil ?: return Route.ASK
        if (ticker() < until || probing) return Route.SKIP
        probing = true
        return Route.PROBE
    }

    @Synchronized
    private fun endProbe() {
        probing = false
    }

    @Synchronized
    private fun onSuccess() {
        failuresInARow = 0
        restUntil = null
        setFailing(false)
    }

    @Synchronized
    private fun onFailure() {
        failuresInARow++
        if (failuresInARow < FAILURES_TO_REST) return
        restUntil = ticker() + REST_NANOS
        setFailing(true)
    }

    private fun setFailing(value: Boolean) {
        if (failing == value) return
        failing = value
        onFailingChanged(value)
    }

    companion object {
        /** Failures in a row before the server rests. One lost request is not enough. */
        const val FAILURES_TO_REST = 3

        /** How long a failing server rests before one query checks it again. */
        const val REST_NANOS = 30_000_000_000L

        private const val NANOS_PER_MILLI = 1_000_000L
    }
}

/**
 * What the tunnel asks (decision 0048): the default race of decision 0028, or the user's own
 * server first. [use] applies a new server to the next query without a new tunnel. It also clears
 * [cache], so no answer from the old server is served again.
 */
internal class UpstreamSelector(
    private val default: ConnectedUpstream,
    private val cache: AnswerCache,
    private val stats: DnsStats,
    /** The upstream for a stored server address, or null when the address is not valid. */
    private val serverFor: (String) -> ConnectedUpstream?,
    private val onFailingChanged: (Boolean) -> Unit = {},
    private val ticker: () -> Long = System::nanoTime,
) : DnsUpstream {
    private class Chosen(
        val url: String,
        val server: ConnectedUpstream,
        val upstream: UserServerUpstream,
    )

    @Volatile private var chosen: Chosen? = null

    /** Completes on the first [use], once the stored choice is known. */
    private val known = CompletableDeferred<Unit>()

    /** The user's server in use, or null for the default servers. */
    val serverUrl: String? get() = chosen?.url

    override suspend fun exchange(query: ByteArray): ByteArray = answer(query).bytes

    override suspend fun answer(query: ByteArray): UpstreamAnswer {
        // Right after a start the settings are still loading. Wait briefly, so the first lookups
        // go to the server the user chose.
        if (!known.isCompleted) withTimeoutOrNull(CHOICE_WAIT_MILLIS) { known.await() }
        return chosen?.upstream?.answer(query) ?: default.answer(query)
    }

    /**
     * Uses the server at [url], or the default servers when it is null or not valid. Returns true
     * when the server changed; the caller then warms the new connection up.
     */
    @Synchronized
    fun use(url: String?): Boolean =
        try {
            change(url)
        } finally {
            known.complete(Unit)
        }

    private fun change(url: String?): Boolean {
        if (url != null && url == chosen?.url) return false
        val server = url?.let(serverFor)
        val next = if (server == null) null else url
        if (next == chosen?.url) return false
        chosen =
            if (server == null || next == null) {
                null
            } else {
                lateinit var upstream: UserServerUpstream
                upstream =
                    UserServerUpstream(server, default, stats, ticker) { failing ->
                        // A late answer from a server the user already left says nothing about the new one.
                        if (chosen?.upstream === upstream) onFailingChanged(failing)
                    }
                Chosen(next, server, upstream)
            }
        cache.clear()
        onFailingChanged(false)
        return true
    }

    /** The filter stopped. A late answer from the user's server then reports nothing. */
    @Synchronized
    fun close() {
        chosen = null
        known.complete(Unit)
    }

    /** Opens the connections ahead of the next lookups. The default servers stay warm: they stand in, and they resolve the user's server. */
    suspend fun warmUp(force: Boolean) {
        coroutineScope {
            launch { default.warmUp(force) }
            chosen?.server?.let { launch { it.warmUp(force) } }
        }
    }

    fun onNetworkChanged() {
        default.onNetworkChanged()
        chosen?.server?.onNetworkChanged()
    }

    companion object {
        /**
         * The upstream for the user's server at [url]: one endpoint, so never a race. Its host
         * resolves over [bootstrap], the default DoH servers (decision 0048). Our app is outside
         * the VPN, so neither request enters the tunnel, even to a routed resolver IP (decision 0028).
         */
        fun serverFor(
            base: OkHttpClient,
            bootstrap: DnsUpstream,
            url: String,
            defaults: List<DohEndpoint> = DohEndpoints.DEFAULT,
        ): DohUpstream? {
            val server = DnsServerUrl.parse(url) ?: return null
            return DohUpstream.single(base, server.url.toHttpUrl(), BootstrapDns.of(defaults, DohDns(bootstrap)))
        }

        /** How long a query waits at start for the stored choice, so the first lookups go to the chosen server. */
        const val CHOICE_WAIT_MILLIS = 2_000L
    }
}

/**
 * Resolves a host over a DoH [upstream], A and AAAA at once (decision 0048). The user's server name
 * is never looked up through the tunnel or the network's plain DNS.
 */
internal class DohDns(
    private val upstream: DnsUpstream,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val name = hostname.lowercase().removeSuffix(".")
        // OkHttp calls this on its own thread and waits for the result.
        val found =
            runBlocking {
                listOf(DnsType.A, DnsType.AAAA).map { async { addresses(name, it) } }.awaitAll().flatten()
            }
        if (found.isEmpty()) throw UnknownHostException("No address for $hostname")
        return found
    }

    private suspend fun addresses(
        name: String,
        type: Int,
    ): List<InetAddress> {
        val query = DnsMessage(0, DnsFlags.RD, listOf(DnsQuestion(name, type))).toByteArray()
        val answer =
            try {
                DnsMessage.parse(upstream.exchange(query))
            } catch (_: IOException) {
                null
            } ?: return emptyList()
        return answer.answers.mapNotNull {
            when (val data = it.data) {
                is RecordData.A -> data.address
                is RecordData.Aaaa -> data.address
                else -> null
            }
        }
    }
}

package com.ghadd.feature.vpn

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A DNS-over-HTTPS resolver and the IP addresses of its host, so we never resolve the host itself. */
data class DohEndpoint(
    val url: String,
    val bootstrapIps: List<String>,
) {
    val host: String get() = url.toHttpUrl().host
}

/** Upstream resolvers (decision 0028). Both are non-filtering and do not send the client subnet (ECS). */
object DohEndpoints {
    val CLOUDFLARE =
        DohEndpoint(
            "https://cloudflare-dns.com/dns-query",
            listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001"),
        )

    /** Quad9 without its threat blocklist. */
    val QUAD9_UNFILTERED =
        DohEndpoint(
            "https://dns10.quad9.net/dns-query",
            listOf("9.9.9.10", "149.112.112.10", "2620:fe::10", "2620:fe::fe:10"),
        )

    /** The first is the default; the next ones are fallbacks in order. */
    val DEFAULT: List<DohEndpoint> = listOf(CLOUDFLARE, QUAD9_UNFILTERED)
}

/** The server answered, but not with a DNS message: an HTTP error, another content type, or garbage. */
class NotDnsAnswerException(
    message: String,
) : IOException(message)

/**
 * RFC 8484 upstream: POSTs the query as `application/dns-message`. Our app is excluded from the
 * VPN, so these sockets never loop.
 *
 * Races the endpoints (decision 0028, amended for item 26): the leader gets the query first. If it
 * has no usable answer after [headStartMillis], or fails, the next endpoint gets it too. The first
 * usable answer wins and the other request is cancelled. A SERVFAIL or REFUSED answer is used only
 * when no endpoint does better. The leader is the first endpoint until it fails; then the
 * endpoint that answered leads, as before the race.
 */
class DohUpstream(
    private val client: OkHttpClient,
    private val endpoints: List<HttpUrl>,
    private val headStartMillis: Long = HEAD_START_MILLIS,
    private val stats: DnsStats = DnsStats(),
    private val ticker: () -> Long = System::nanoTime,
) : ConnectedUpstream {
    init {
        require(endpoints.isNotEmpty()) { "No DoH endpoint" }
    }

    @Volatile private var leader = 0

    @Volatile private var lastWarmUp: Long? = null

    /** What one request to one endpoint gave. */
    private sealed interface Event {
        class Answer(
            val index: Int,
            val bytes: ByteArray,
        ) : Event

        class Failure(
            val index: Int,
            val error: IOException,
        ) : Event

        /** The head start that began when [launched] requests were running is over. */
        class HeadStartOver(
            val launched: Int,
        ) : Event
    }

    override suspend fun exchange(query: ByteArray): ByteArray {
        val started = ticker()
        val first = leader
        val order = endpoints.indices.map { (first + it) % endpoints.size }
        var asked = 1
        try {
            val (index, answer) = race(order, query) { asked = it }
            stats.onUpstreamAnswer((ticker() - started) / NANOS_PER_MILLI, primary = index == 0, hedged = asked > 1)
            return answer
        } catch (e: IOException) {
            stats.onUpstreamFailure(hedged = asked > 1)
            throw e
        }
    }

    /**
     * Opens a connection to each endpoint before apps need it, with a query for the root's name
     * servers: it says nothing about the user. At most once a minute unless [force].
     */
    override suspend fun warmUp(force: Boolean) {
        val now = ticker()
        val last = lastWarmUp
        if (!force && last != null && now - last < WARM_UP_EVERY_NANOS) return
        lastWarmUp = now
        coroutineScope {
            for (url in endpoints) {
                launch {
                    try {
                        post(url, ROOT_NS_QUERY)
                    } catch (_: IOException) {
                        // The next real query tries again.
                    }
                }
            }
        }
    }

    /**
     * The default network changed. Idle connections belong to the old one, where they may hang until
     * a timeout, so they are closed. Connections with requests in flight finish on their own.
     */
    override fun onNetworkChanged() {
        client.connectionPool.evictAll()
    }

    /** Returns the winner's endpoint index and answer. Reports how many endpoints were asked through [onAsked]. */
    private suspend fun race(
        order: List<Int>,
        query: ByteArray,
        onAsked: (Int) -> Unit,
    ): Pair<Int, ByteArray> =
        coroutineScope {
            try {
                Race(this, order, query, onAsked).run()
            } finally {
                // Cancels the losing request and any head-start timer.
                coroutineContext.cancelChildren()
            }
        }

    /** One query's race. Only [run]'s coroutine touches its state; requests report through [events]. */
    private inner class Race(
        private val scope: CoroutineScope,
        private val order: List<Int>,
        private val query: ByteArray,
        private val onAsked: (Int) -> Unit,
    ) {
        private val events = Channel<Event>(Channel.UNLIMITED)
        private var launched = 0
        private var running = 0
        private var fallback: Event.Answer? = null
        private var failure: IOException? = null
        private var leaderFailed = false

        suspend fun run(): Pair<Int, ByteArray> {
            askNext()
            while (true) {
                when (val event = events.receive()) {
                    is Event.HeadStartOver -> if (event.launched == launched && launched < order.size) askNext()
                    is Event.Answer -> {
                        running--
                        if (usable(event.bytes)) {
                            // Only a failure moves the lead; a slow leader keeps it.
                            if (leaderFailed) leader = event.index
                            return event.index to event.bytes
                        }
                        fallback = event
                        afterMiss()?.let { return it }
                    }
                    is Event.Failure -> {
                        running--
                        if (event.error is InterruptedIOException) stats.onTimeout()
                        if (event.index == order.first()) leaderFailed = true
                        failure = event.error
                        afterMiss()?.let { return it }
                    }
                }
            }
        }

        /** No usable answer from one endpoint: ask the next at once, else wait for the others, else give up. */
        private fun afterMiss(): Pair<Int, ByteArray>? {
            if (launched < order.size) {
                askNext()
                return null
            }
            if (running > 0) return null
            val last = fallback ?: throw failure ?: IOException("No DoH endpoint")
            return last.index to last.bytes
        }

        private fun askNext() {
            val index = order[launched++]
            running++
            onAsked(launched)
            scope.launch {
                val event =
                    try {
                        Event.Answer(index, post(endpoints[index], query))
                    } catch (e: IOException) {
                        Event.Failure(index, e)
                    }
                events.send(event)
            }
            if (launched < order.size) {
                val mark = launched
                scope.launch {
                    delay(headStartMillis)
                    events.send(Event.HeadStartOver(mark))
                }
            }
        }
    }

    private suspend fun post(
        url: HttpUrl,
        query: ByteArray,
    ): ByteArray {
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", DNS_MESSAGE)
                .post(query.toRequestBody(DNS_MESSAGE_TYPE))
                .build()
        val call = client.newCall(request)
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(
                        call: Call,
                        e: IOException,
                    ) = continuation.resumeWithException(e)

                    override fun onResponse(
                        call: Call,
                        response: Response,
                    ) {
                        val result = runCatching { response.use { read(it) } }
                        result.fold(continuation::resume, continuation::resumeWithException)
                    }
                },
            )
        }
    }

    private fun read(response: Response): ByteArray {
        if (!response.isSuccessful) throw NotDnsAnswerException("DoH HTTP ${response.code}")
        val type = response.body.contentType()
        if (type == null || "${type.type}/${type.subtype}" != DNS_MESSAGE) throw NotDnsAnswerException("DoH content type $type")
        val source = response.body.source()
        if (source.request(MAX_MESSAGE + 1L)) throw NotDnsAnswerException("DoH answer too large")
        val bytes = source.readByteArray()
        // A DNS header with QR set. The tunnel checks the rest; garbage here lets the other endpoint win.
        if (bytes.size < DNS_HEADER || bytes[2].toInt() and QR_BIT == 0) throw NotDnsAnswerException("DoH answer is not a DNS response")
        return bytes
    }

    companion object {
        private const val DNS_MESSAGE = "application/dns-message"
        private val DNS_MESSAGE_TYPE = DNS_MESSAGE.toMediaType()
        private const val MAX_MESSAGE = 65_535
        private const val DNS_HEADER = 12
        private const val QR_BIT = 0x80
        private const val RCODE_SERVFAIL = 2
        private const val RCODE_REFUSED = 5
        private const val NANOS_PER_MILLI = 1_000_000L

        /** Timeout for one query to one endpoint. A failed endpoint then costs at most this. */
        const val CALL_TIMEOUT_SECONDS = 4L

        /**
         * How long the leader has alone before the next endpoint is asked too. A warm DoH request
         * takes about one round trip; most answers on Wi-Fi and 4G come within it. A lost packet or a
         * stalled connection waits for the other endpoint instead of the 4 s timeout.
         */
        const val HEAD_START_MILLIS = 80L

        /** Warm-ups at most once a minute, except after a network change. */
        private const val WARM_UP_EVERY_NANOS = 60_000_000_000L

        /** `. IN NS`, id 0, RD: the same for every user, so it reveals nothing. */
        private val ROOT_NS_QUERY = byteArrayOf(0, 0, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 1)

        /** True for an answer worth returning at once: not SERVFAIL or REFUSED. */
        private fun usable(answer: ByteArray): Boolean {
            val rcode = answer[3].toInt() and 0x0f
            return rcode != RCODE_SERVFAIL && rcode != RCODE_REFUSED
        }

        /** Builds the upstream for [endpoints], with their bootstrap IPs, on top of [base]. */
        fun create(
            base: OkHttpClient,
            endpoints: List<DohEndpoint> = DohEndpoints.DEFAULT,
            stats: DnsStats = DnsStats(),
        ): DohUpstream {
            val client = configure(base.newBuilder().dns(BootstrapDns.of(endpoints))).build()
            return DohUpstream(client, endpoints.map { it.url.toHttpUrl() }, stats = stats)
        }

        /**
         * Builds the upstream for the user's own server (decision 0048). It has one endpoint, so it
         * never races. [dns] resolves its host; an IP-literal host needs no lookup.
         */
        internal fun single(
            base: OkHttpClient,
            url: HttpUrl,
            dns: Dns,
            stats: DnsStats = DnsStats(),
        ): DohUpstream = DohUpstream(configure(base.newBuilder().dns(dns)).build(), listOf(url), stats = stats)

        /**
         * Timeouts and a dispatcher that never queues our queries. OkHttp allows 5 requests per host
         * by default, and every query goes to one host or two; with the race, each query may have a
         * request to both. HTTP/2 carries them all on one pooled connection per host.
         */
        internal fun configure(builder: OkHttpClient.Builder): OkHttpClient.Builder {
            val dispatcher =
                Dispatcher().apply {
                    maxRequests = MAX_IN_FLIGHT * 2
                    maxRequestsPerHost = MAX_IN_FLIGHT
                }
            return builder
                .dispatcher(dispatcher)
                .connectTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }

        /** Same bound as the tunnel's in-flight queries. */
        const val MAX_IN_FLIGHT = 64
    }
}

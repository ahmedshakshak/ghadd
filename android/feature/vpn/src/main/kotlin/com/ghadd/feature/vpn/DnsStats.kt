package com.ghadd.feature.vpn

import com.ghadd.core.dns.RefusalKind
import kotlin.math.ceil

/** Where the answer to one DNS query came from. */
enum class AnswerSource {
    /** The filter answered at once: a block, or an error for a query it cannot forward. */
    LOCAL,

    /** Our cache, within the TTL. */
    CACHE,

    /** Our cache after the TTL: served with a 30 s TTL while it refreshes (decision 0028, RFC 8767). */
    STALE,

    /** The DoH upstream. */
    UPSTREAM,
}

/**
 * The site filter's speed numbers since the app started (phone review item 26). In memory only:
 * never stored, never sent. Upstream times cover the whole race, from the first request to the
 * first usable answer.
 */
data class DnsSpeedSummary(
    val queries: Long = 0,
    val local: Long = 0,
    val cacheHits: Long = 0,
    val staleHits: Long = 0,
    val upstream: Long = 0,
    /** Upstream queries that refresh a stale entry in the background. Nobody waits for them. */
    val refreshes: Long = 0,
    /** Upstream answers in the time window. */
    val upstreamSamples: Long = 0,
    val upstreamP50Millis: Long? = null,
    val upstreamP95Millis: Long? = null,
    /** Races the primary resolver (Cloudflare) won. */
    val primaryWins: Long = 0,
    /** Races the secondary resolver (Quad9) won. */
    val secondaryWins: Long = 0,
    /** Queries that also went to the second resolver, after the head start or an error. */
    val hedged: Long = 0,
    /** Requests to one resolver that timed out. */
    val timeouts: Long = 0,
    /** Upstream queries that no resolver answered. */
    val upstreamFailures: Long = 0,
    /** SERVFAIL answers sent to apps, ours or upstream's. */
    val servfails: Long = 0,
    /** TCP resets sent for routed resolver IPs. */
    val tcpResets: Long = 0,
    /** ICMP port unreachable messages sent for routed resolver IPs. */
    val portUnreachable: Long = 0,
    /** Resets and ICMP messages the rate limit held back; those packets were dropped. */
    val refusalsHeldBack: Long = 0,
    /** Most upstream queries in flight at once. */
    val inFlightPeak: Int = 0,
    /** Queries answered with SERVFAIL because the in-flight bound was reached. */
    val overloaded: Long = 0,
    /** Queries the user's own DNS server answered (decision 0048). */
    val userServerAnswers: Long = 0,
    /** Queries the user's server did not answer, so Cloudflare or Quad9 answered instead (decision 0048). */
    val userServerFallbacks: Long = 0,
) {
    /** One line for logcat (tag `GhaddDebug`). Counts only, never names. */
    fun logLine(): String =
        "dns queries=$queries local=$local cache=$cacheHits stale=$staleHits upstream=$upstream refresh=$refreshes " +
            "p50=${upstreamP50Millis ?: "-"}ms p95=${upstreamP95Millis ?: "-"}ms primary=$primaryWins secondary=$secondaryWins " +
            "hedged=$hedged timeouts=$timeouts failed=$upstreamFailures servfail=$servfails rst=$tcpResets " +
            "icmp=$portUnreachable heldBack=$refusalsHeldBack inFlightPeak=$inFlightPeak overloaded=$overloaded " +
            "userServer=$userServerAnswers userServerFallback=$userServerFallbacks"
}

/**
 * Counts for [DnsSpeedSummary]. Thread safe. While [logEnabled] is true (debug reports on, decision
 * 0046), each query may [log] the summary line, at most once every [LOG_EVERY_NANOS].
 */
class DnsStats(
    private val ticker: () -> Long = System::nanoTime,
    private val logEnabled: () -> Boolean = { false },
    private val log: (String) -> Unit = {},
) {
    private var summary = DnsSpeedSummary()
    private val latency = LatencyWindow(WINDOW)
    private var lastLog: Long? = null

    /** A DNS query from the tunnel, counted before it is answered. */
    @Synchronized
    fun onQuery() {
        summary = summary.copy(queries = summary.queries + 1)
        maybeLog()
    }

    @Synchronized
    fun onAnswer(source: AnswerSource) {
        summary =
            when (source) {
                AnswerSource.LOCAL -> summary.copy(local = summary.local + 1)
                AnswerSource.CACHE -> summary.copy(cacheHits = summary.cacheHits + 1)
                AnswerSource.STALE -> summary.copy(staleHits = summary.staleHits + 1)
                AnswerSource.UPSTREAM -> summary.copy(upstream = summary.upstream + 1)
            }
    }

    @Synchronized
    fun onRefresh() {
        summary = summary.copy(refreshes = summary.refreshes + 1)
    }

    /** A usable upstream answer after [millis]. [primary] when the first endpoint won; [hedged] when both were asked. */
    @Synchronized
    fun onUpstreamAnswer(
        millis: Long,
        primary: Boolean,
        hedged: Boolean,
    ) {
        latency.add(millis.coerceAtLeast(0))
        summary =
            summary.copy(
                primaryWins = summary.primaryWins + if (primary) 1 else 0,
                secondaryWins = summary.secondaryWins + if (primary) 0 else 1,
                hedged = summary.hedged + if (hedged) 1 else 0,
            )
    }

    /** No resolver answered. [hedged] when both were asked. */
    @Synchronized
    fun onUpstreamFailure(hedged: Boolean) {
        summary =
            summary.copy(
                upstreamFailures = summary.upstreamFailures + 1,
                hedged = summary.hedged + if (hedged) 1 else 0,
            )
    }

    /** The user's own server answered after [millis] (decision 0048). Its time joins the upstream percentiles. */
    @Synchronized
    fun onUserServerAnswer(millis: Long) {
        latency.add(millis.coerceAtLeast(0))
        summary = summary.copy(userServerAnswers = summary.userServerAnswers + 1)
    }

    /** The default servers answered for the user's server, which failed or is resting. [timeout] when it timed out. */
    @Synchronized
    fun onUserServerFallback(timeout: Boolean) {
        summary =
            summary.copy(
                userServerFallbacks = summary.userServerFallbacks + 1,
                timeouts = summary.timeouts + if (timeout) 1 else 0,
            )
    }

    @Synchronized
    fun onTimeout() {
        summary = summary.copy(timeouts = summary.timeouts + 1)
    }

    @Synchronized
    fun onServfail() {
        summary = summary.copy(servfails = summary.servfails + 1)
    }

    @Synchronized
    fun onOverloaded() {
        summary = summary.copy(overloaded = summary.overloaded + 1)
    }

    @Synchronized
    fun onRefusal(kind: RefusalKind) {
        summary =
            when (kind) {
                RefusalKind.TCP_RESET -> summary.copy(tcpResets = summary.tcpResets + 1)
                RefusalKind.PORT_UNREACHABLE -> summary.copy(portUnreachable = summary.portUnreachable + 1)
            }
    }

    @Synchronized
    fun onRefusalHeldBack() {
        summary = summary.copy(refusalsHeldBack = summary.refusalsHeldBack + 1)
    }

    /** [count] upstream queries are in flight now. */
    @Synchronized
    fun onInFlight(count: Int) {
        if (count > summary.inFlightPeak) summary = summary.copy(inFlightPeak = count)
    }

    @Synchronized
    fun summary(): DnsSpeedSummary =
        summary.copy(
            upstreamSamples = latency.total,
            upstreamP50Millis = latency.percentile(P50),
            upstreamP95Millis = latency.percentile(P95),
        )

    private fun maybeLog() {
        if (!logEnabled()) return
        val now = ticker()
        val last = lastLog
        if (last != null && now - last < LOG_EVERY_NANOS) return
        lastLog = now
        log(summary().logLine())
    }

    companion object {
        /** Upstream answers kept for the percentiles. */
        const val WINDOW = 500

        /** At most one debug line a minute. */
        const val LOG_EVERY_NANOS = 60_000_000_000L

        private const val P50 = 0.5
        private const val P95 = 0.95
    }
}

/** The newest [capacity] samples, for nearest-rank percentiles. Not thread safe. */
internal class LatencyWindow(
    private val capacity: Int,
) {
    private val samples = LongArray(capacity)
    private var next = 0
    private var size = 0

    /** Samples ever added. */
    var total: Long = 0
        private set

    fun add(value: Long) {
        samples[next] = value
        next = (next + 1) % capacity
        if (size < capacity) size++
        total++
    }

    /** Nearest-rank percentile, [p] in 0..1. Null when empty. */
    fun percentile(p: Double): Long? {
        if (size == 0) return null
        val sorted = samples.copyOf(size).also { it.sort() }
        return sorted[(ceil(p * size).toInt()).coerceIn(1, size) - 1]
    }
}

/**
 * Token bucket for refusals (TCP resets, ICMP unreachable): at most [burst] at once, then
 * [perSecond]. A client that retries in a tight loop then gets drops, not a flood. Thread safe.
 */
internal class RefusalLimiter(
    private val burst: Int = BURST,
    private val perSecond: Int = PER_SECOND,
    private val ticker: () -> Long = System::nanoTime,
) {
    private var tokens = burst.toDouble()
    private var last = ticker()

    @Synchronized
    fun tryTake(): Boolean {
        val now = ticker()
        tokens = minOf(burst.toDouble(), tokens + (now - last).coerceAtLeast(0) * perSecond / NANOS_PER_SECOND)
        last = now
        if (tokens < 1) return false
        tokens -= 1
        return true
    }

    companion object {
        const val BURST = 50
        const val PER_SECOND = 50
        private const val NANOS_PER_SECOND = 1e9
    }
}

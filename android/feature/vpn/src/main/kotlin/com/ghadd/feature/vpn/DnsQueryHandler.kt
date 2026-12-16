package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.DomainHash
import com.ghadd.core.dns.Decision
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsResponses
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.PacketCodec
import com.ghadd.core.dns.PacketParseResult
import com.ghadd.core.dns.RecordData
import com.ghadd.core.dns.UdpPacket
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** What the tunnel does with one packet. */
internal sealed interface Step {
    /** Not a DNS query we can answer. */
    data object Drop : Step

    /** Answer known at once: write [packet] back to the tunnel. */
    class Reply(
        val packet: ByteArray,
    ) : Step

    /** Needs the upstream: run [DnsQueryHandler.resolve] off the reader thread. */
    class Pending internal constructor(
        internal val packet: UdpPacket,
        internal val query: DnsMessage,
        internal val rewriteTarget: String?,
        /** Asked while paused: forwarded unfiltered, uncached, with short TTLs. */
        internal val passThrough: Boolean = false,
        /** A filtered forward. Its event waits for the answer, whose CNAME chain may block it. */
        internal val forwarded: Forwarded? = null,
    ) : Step
}

/** A forward decision, kept until the answer is checked for CNAME cloaking. */
internal class Forwarded(
    val atMillis: Long,
    val question: DnsQuestion,
    val decision: Decision.Forward,
    val snapshot: FilterSnapshot,
) {
    /** The block when the answer's CNAME chain reaches a blocked name, or null. */
    fun cnameBlock(answer: DnsMessage): Decision.Block? {
        // Allowing the queried name allows its chain.
        if (decision.allowedBy != null) return null
        val targets = answer.answers.mapNotNull { (it.data as? RecordData.Cname)?.target }
        if (targets.isEmpty()) return null
        return snapshot.engine.cnameBlock(targets, snapshot.settings)
    }

    /** One event per query: the block found in the chain, else the forward. */
    fun event(block: Decision.Block?): DnsEvent = DnsEvent.of(atMillis, question, block ?: decision)
}

/**
 * Answers DNS queries read from the tunnel (decisions 0004, 0022). Thread safe.
 *
 * [handle] runs on the reader thread and never blocks: blocks, errors and cache hits are answered
 * at once. Forwards and rewrites come back as [Step.Pending] for [resolve].
 */
internal class DnsQueryHandler(
    private val filter: FilterHolder,
    private val upstream: DnsUpstream,
    private val cache: AnswerCache,
    private val events: (DnsEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Called from the reader thread for a query asked after [FilterHolder.pausedUntil]. */
    private val onPauseOver: () -> Unit = {},
) {
    fun handle(
        buffer: ByteArray,
        length: Int,
    ): Step {
        val packet = (PacketCodec.parse(buffer, length) as? PacketParseResult.Udp)?.packet ?: return Step.Drop
        if (packet.destinationPort != DNS_PORT) return Step.Drop
        val query = DnsMessage.parse(packet.payload) ?: return Step.Drop
        if (query.isResponse) return Step.Drop
        if (query.opcode != OPCODE_QUERY) return reply(packet, notImplemented(query))
        // Decision 0022: zero or several questions cannot be decided, so they are never forwarded.
        if (query.questions.size != 1) return reply(packet, DnsResponses.formErr(query))
        val question = query.questions.single()

        if (filter.paused) {
            // Under lockdown the tunnel stays up during a pause; a late timer must not keep it unfiltered.
            if (clock() >= filter.pausedUntil) onPauseOver()
            return Step.Pending(packet, query, null, passThrough = true)
        }
        val snapshot = filter.snapshot
        val decision = snapshot.engine.decide(question, snapshot.settings)
        val now = clock()
        return when (decision) {
            is Decision.Block -> {
                events(DnsEvent.of(now, question, decision))
                reply(packet, DnsResponses.block(query, decision))
            }
            is Decision.Rewrite -> {
                events(DnsEvent.of(now, question, decision))
                Step.Pending(packet, query, decision.target)
            }
            is Decision.Forward -> forward(packet, query, Forwarded(now, question, decision, snapshot))
        }
    }

    /**
     * Runs the upstream part of [step] and returns the reply packet. Upstream failures give
     * SERVFAIL, and so does any bug on the way, such as a rewrite target that cannot be encoded:
     * one bad answer must not stop the tunnel (review 2026-12-16).
     */
    suspend fun resolve(step: Step.Pending): ByteArray {
        var block: Decision.Block? = null
        val answer =
            try {
                when {
                    step.rewriteTarget != null -> rewrite(step.query, step.rewriteTarget)
                    step.passThrough -> passThrough(step)
                    else -> forwardUpstream(step) { block = it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                DnsResponses.servfail(step.query).toByteArray()
            } catch (_: RuntimeException) {
                DnsResponses.servfail(step.query).toByteArray()
            }
        step.forwarded?.let { events(it.event(block)) }
        return PacketCodec.build(step.packet.reply(answer))
    }

    /** Reply for a query we have no capacity for. The client may retry. A forward still logs its decision. */
    fun overloaded(step: Step.Pending): ByteArray {
        step.forwarded?.let { events(it.event(null)) }
        return PacketCodec.build(step.packet.reply(DnsResponses.servfail(step.query).toByteArray()))
    }

    private fun forward(
        packet: UdpPacket,
        query: DnsMessage,
        forwarded: Forwarded,
    ): Step {
        val hit = cache.get(AnswerCache.keyFor(query)) ?: return Step.Pending(packet, query, null, forwarded = forwarded)
        // The cache sits before the chain check, so a list change applies to cached chains at once.
        val block = forwarded.cnameBlock(hit.message)
        events(forwarded.event(block))
        if (block != null) return reply(packet, DnsResponses.block(query, block))
        return Step.Reply(PacketCodec.build(packet.reply(fromCache(query, hit))))
    }

    /** Forwards upstream and caches the answer. A CNAME chain that reaches a blocked name is answered as blocked (review 2026-12-16). */
    private suspend fun forwardUpstream(
        step: Step.Pending,
        onBlock: (Decision.Block) -> Unit,
    ): ByteArray {
        val query = step.query
        val (response, raw) = exchange(step)
        cache.put(AnswerCache.keyFor(query), response, raw)
        val block = step.forwarded?.cnameBlock(response)
        if (block != null) {
            onBlock(block)
            return DnsResponses.block(query, block).toByteArray()
        }
        return fit(query, response.copy(id = query.id), withId(raw, query.id))
    }

    /**
     * A query asked while paused under always-on lockdown, where the tunnel stays up. TTLs are cut to
     * [PAUSED_TTL], so Android asks again soon after the resume and the filter applies. Our cache
     * neither serves nor keeps these answers.
     */
    private suspend fun passThrough(step: Step.Pending): ByteArray {
        val query = step.query
        val (response, _) = exchange(step)
        val short =
            response.copy(
                id = query.id,
                answers = response.answers.map(::capTtl),
                authorities = response.authorities.map(::capTtl),
                additionals = response.additionals.map { if (it.type == DnsType.OPT) it else capTtl(it) },
            )
        return fit(query, short, null)
    }

    /** Sends the client's query upstream and checks the answer. Returns it parsed and as raw bytes. */
    private suspend fun exchange(step: Step.Pending): Pair<DnsMessage, ByteArray> {
        // RFC 8484 section 4.1: use id 0 so HTTP caches can share answers. The client's id goes back on the reply.
        val raw = upstream.exchange(withId(step.packet.payload, 0))
        val response = DnsMessage.parse(raw) ?: throw IOException("Malformed upstream answer")
        if (!response.isResponse ||
            !sameQuestion(response, step.query.questions.single())
        ) {
            throw IOException("Upstream answered another question")
        }
        return response to raw
    }

    private fun capTtl(record: DnsRecord): DnsRecord = if (record.ttl <= PAUSED_TTL) record else record.copy(ttl = PAUSED_TTL)

    private suspend fun rewrite(
        query: DnsMessage,
        target: String,
    ): ByteArray {
        val q = query.questions.single()
        val targetQuestion = DnsQuestion(target, q.type, q.dnsClass)
        val key = AnswerCache.keyFor(targetQuestion)
        val upstreamAnswer =
            cache.get(key)?.message ?: run {
                val raw = upstream.exchange(DnsMessage(0, DnsFlags.RD, listOf(targetQuestion)).toByteArray())
                val response = DnsMessage.parse(raw) ?: throw IOException("Malformed upstream answer")
                if (!response.isResponse || !sameQuestion(response, targetQuestion)) throw IOException("Upstream answered another question")
                cache.put(key, response, raw)
                response
            }
        val answer = DnsResponses.rewrite(query, target, upstreamAnswer)
        return fit(query, answer, null)
    }

    private fun fromCache(
        query: DnsMessage,
        hit: AnswerCache.Hit,
    ): ByteArray = fit(query, hit.message.copy(id = query.id, questions = query.questions), hit.raw?.let { withId(it, query.id) })

    /**
     * Encodes [answer] within the client's UDP size. [raw] is the same answer as upstream sent it,
     * with name compression, used when the encoding is too large. If neither fits, the client gets
     * an empty answer with TC set.
     */
    private fun fit(
        query: DnsMessage,
        answer: DnsMessage,
        raw: ByteArray?,
    ): ByteArray {
        val limit = udpLimit(query)
        val encoded = runCatching { answer.toByteArray() }.getOrNull()
        if (encoded != null && encoded.size <= limit) return encoded
        if (raw != null && raw.size <= limit) return raw
        return answer
            .copy(flags = answer.flags or DnsFlags.TC, answers = emptyList(), authorities = emptyList(), additionals = emptyList())
            .toByteArray()
    }

    private fun reply(
        packet: UdpPacket,
        answer: DnsMessage,
    ): Step = Step.Reply(PacketCodec.build(packet.reply(answer.toByteArray())))

    private fun notImplemented(query: DnsMessage): DnsMessage {
        val formErr = DnsResponses.formErr(query)
        return formErr.copy(flags = (formErr.flags and DnsFlags.RCODE_MASK.inv()) or RCODE_NOTIMP)
    }

    companion object {
        const val DNS_PORT = 53
        private const val OPCODE_QUERY = 0
        private const val RCODE_NOTIMP = 4
        private const val CLASSIC_UDP_LIMIT = 512

        /** Longest TTL of an answer forwarded while paused, in seconds. */
        const val PAUSED_TTL = 30L

        /** Largest DNS payload in one tunnel packet: MTU minus IPv6 and UDP headers. */
        const val MAX_UDP_PAYLOAD = TunnelConfig.MTU - 40 - 8

        /** The client's UDP buffer: 512 without EDNS, else its advertised size (RFC 6891), at most [MAX_UDP_PAYLOAD]. */
        fun udpLimit(query: DnsMessage): Int {
            val opt = query.additionals.firstOrNull { it.type == DnsType.OPT } ?: return CLASSIC_UDP_LIMIT
            return opt.dnsClass.coerceIn(CLASSIC_UDP_LIMIT, MAX_UDP_PAYLOAD)
        }

        fun withId(
            message: ByteArray,
            id: Int,
        ): ByteArray =
            message.copyOf().also {
                it[0] = (id ushr 8).toByte()
                it[1] = id.toByte()
            }

        private fun sameQuestion(
            response: DnsMessage,
            question: DnsQuestion,
        ): Boolean {
            val asked = response.questions.singleOrNull() ?: return false
            return asked.type == question.type &&
                asked.dnsClass == question.dnsClass &&
                DomainHash.normalizeQuery(asked.name) == DomainHash.normalizeQuery(question.name)
        }
    }
}

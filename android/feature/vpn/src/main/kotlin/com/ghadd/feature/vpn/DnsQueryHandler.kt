package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.DomainHash
import com.ghadd.core.dns.Decision
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsResponses
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.PacketCodec
import com.ghadd.core.dns.PacketParseResult
import com.ghadd.core.dns.PacketRefusal
import com.ghadd.core.dns.RecordData
import com.ghadd.core.dns.UdpPacket
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** What the tunnel does with one packet. */
internal sealed interface Step {
    /** Not a DNS query we can answer, and nothing to refuse. */
    data object Drop : Step

    /**
     * Answer known at once: write [packet] back to the tunnel. A stale cache answer also carries a
     * [refresh] to run in the background when there is capacity.
     */
    class Reply internal constructor(
        val packet: ByteArray,
        internal val refresh: Refresh? = null,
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

/** An expired cache entry was served stale: ask [question] upstream again and store the answer under [key] (RFC 8767). */
internal class Refresh(
    val key: AnswerCache.Key,
    val question: DnsQuestion,
    /** The query to send upstream, id 0. */
    val query: ByteArray,
)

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
 * at once. Forwards and rewrites come back as [Step.Pending] for [resolve]. Other packets to the
 * routed resolver IPs are refused at once (decision 0028, amended for item 26).
 */
internal class DnsQueryHandler(
    private val filter: FilterHolder,
    private val upstream: DnsUpstream,
    private val cache: AnswerCache,
    private val events: (DnsEvent) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Called from the reader thread for a query asked after [FilterHolder.pausedUntil]. */
    private val onPauseOver: () -> Unit = {},
    private val stats: DnsStats = DnsStats(),
    private val refusals: RefusalLimiter = RefusalLimiter(),
) {
    fun handle(
        buffer: ByteArray,
        length: Int,
    ): Step {
        val packet = (PacketCodec.parse(buffer, length) as? PacketParseResult.Udp)?.packet
        if (packet == null || packet.destinationPort != DNS_PORT) return refuse(buffer, length)
        val query = DnsMessage.parse(packet.payload) ?: return Step.Drop
        if (query.isResponse) return Step.Drop
        stats.onQuery()
        if (query.opcode != OPCODE_QUERY) return local(reply(packet, notImplemented(query)))
        // Decision 0022: zero or several questions cannot be decided, so they are never forwarded.
        if (query.questions.size != 1) return local(reply(packet, DnsResponses.formErr(query)))
        val question = query.questions.single()

        if (filter.paused) {
            // Under lockdown the tunnel stays up during a pause; a late timer must not keep it unfiltered.
            if (clock() >= filter.pausedUntil) onPauseOver()
            return toUpstream(Step.Pending(packet, query, null, passThrough = true))
        }
        val snapshot = filter.snapshot
        val decision = snapshot.engine.decide(question, snapshot.settings)
        val now = clock()
        return when (decision) {
            is Decision.Block -> {
                events(DnsEvent.of(now, question, decision))
                local(reply(packet, DnsResponses.block(query, decision)))
            }
            is Decision.Rewrite -> {
                events(DnsEvent.of(now, question, decision))
                rewriteFromCache(packet, query, decision.target)
            }
            is Decision.Forward -> forward(packet, query, Forwarded(now, question, decision, snapshot))
        }
    }

    /**
     * A TCP segment, or a UDP datagram not to port 53, reached the tunnel: encrypted DNS to a routed
     * resolver IP. A reset or ICMP port unreachable makes the client fall back at once; a drop made
     * it wait for a timeout. Rate limited; beyond the limit the packet is dropped as before.
     */
    private fun refuse(
        buffer: ByteArray,
        length: Int,
    ): Step {
        val refusal = PacketRefusal.refuse(buffer, length) ?: return Step.Drop
        if (!refusals.tryTake()) {
            stats.onRefusalHeldBack()
            return Step.Drop
        }
        stats.onRefusal(refusal.kind)
        return Step.Reply(refusal.packet)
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
        if (isServfail(answer)) stats.onServfail()
        step.forwarded?.let { events(it.event(block)) }
        return PacketCodec.build(step.packet.reply(answer))
    }

    /** Reply for a query we have no capacity for. The client may retry. A forward still logs its decision. */
    fun overloaded(step: Step.Pending): ByteArray {
        stats.onOverloaded()
        stats.onServfail()
        step.forwarded?.let { events(it.event(null)) }
        return PacketCodec.build(step.packet.reply(DnsResponses.servfail(step.query).toByteArray()))
    }

    /**
     * Fetches a stale entry again and stores the answer. A failure keeps the stale entry; nobody
     * waits for it. So does a stand-in answer for the user's server (decision 0048).
     */
    suspend fun refresh(refresh: Refresh) {
        stats.onRefresh()
        try {
            val generation = cache.generation
            val answer = upstream.answer(refresh.query)
            if (answer.standIn) return
            cache.put(refresh.key, checked(answer.bytes, refresh.question), answer.bytes, generation)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
        } catch (_: RuntimeException) {
        }
    }

    private fun forward(
        packet: UdpPacket,
        query: DnsMessage,
        forwarded: Forwarded,
    ): Step {
        val key = AnswerCache.keyFor(query)
        val hit = cache.get(key) ?: return toUpstream(Step.Pending(packet, query, null, forwarded = forwarded))
        // The cache sits before the chain check, so a list change applies to cached chains at once.
        // The filter decided before the cache too, so a stale answer is never served for a name it blocks now.
        val block = forwarded.cnameBlock(hit.message)
        events(forwarded.event(block))
        if (block != null) return local(reply(packet, DnsResponses.block(query, block)))
        stats.onAnswer(if (hit.stale) AnswerSource.STALE else AnswerSource.CACHE)
        val refresh = if (hit.refresh) Refresh(key, forwarded.question, withId(packet.payload, 0)) else null
        return Step.Reply(PacketCodec.build(packet.reply(fromCache(query, hit))), refresh)
    }

    /** A rewrite whose target is cached is answered at once; else it waits for the target's answer. */
    private fun rewriteFromCache(
        packet: UdpPacket,
        query: DnsMessage,
        target: String,
    ): Step {
        val targetQuestion = targetQuestion(query, target)
        val key = AnswerCache.keyFor(targetQuestion)
        val hit = cache.get(key) ?: return toUpstream(Step.Pending(packet, query, target))
        stats.onAnswer(if (hit.stale) AnswerSource.STALE else AnswerSource.CACHE)
        val answer =
            try {
                fit(query, DnsResponses.rewrite(query, target, hit.message), null)
            } catch (_: RuntimeException) {
                // Any error while an answer is built gives SERVFAIL (decision 0041).
                stats.onServfail()
                DnsResponses.servfail(query).toByteArray()
            }
        val refresh = if (hit.refresh) Refresh(key, targetQuestion, targetQuery(targetQuestion)) else null
        return Step.Reply(PacketCodec.build(packet.reply(answer)), refresh)
    }

    private fun local(step: Step): Step = step.also { stats.onAnswer(AnswerSource.LOCAL) }

    private fun toUpstream(step: Step.Pending): Step = step.also { stats.onAnswer(AnswerSource.UPSTREAM) }

    /**
     * Forwards upstream and caches the answer. A CNAME chain that reaches a blocked name is answered
     * as blocked (review 2026-12-16). A stand-in for the user's server is not cached and gets short
     * TTLs (decision 0048).
     */
    private suspend fun forwardUpstream(
        step: Step.Pending,
        onBlock: (Decision.Block) -> Unit,
    ): ByteArray {
        val query = step.query
        val generation = cache.generation
        val exchanged = exchange(step)
        val response = exchanged.message
        val standIn = exchanged.standIn
        if (!standIn) cache.put(AnswerCache.keyFor(query), response, exchanged.raw, generation)
        val block = step.forwarded?.cnameBlock(response)
        if (block != null) {
            onBlock(block)
            return DnsResponses.block(query, block).toByteArray()
        }
        if (standIn) return fit(query, shortTtls(response).copy(id = query.id), null)
        return fit(query, response.copy(id = query.id), withId(exchanged.raw, query.id))
    }

    /**
     * A query asked while paused under always-on lockdown, where the tunnel stays up. TTLs are cut to
     * [PAUSED_TTL], so Android asks again soon after the resume and the filter applies. Our cache
     * neither serves nor keeps these answers.
     */
    private suspend fun passThrough(step: Step.Pending): ByteArray {
        val query = step.query
        val response = exchange(step).message
        return fit(query, shortTtls(response).copy(id = query.id), null)
    }

    private fun shortTtls(response: DnsMessage): DnsMessage =
        response.copy(
            answers = response.answers.map(::capTtl),
            authorities = response.authorities.map(::capTtl),
            additionals = response.additionals.map { if (it.type == DnsType.OPT) it else capTtl(it) },
        )

    /** An upstream answer, parsed and as raw bytes. */
    private class Exchanged(
        val message: DnsMessage,
        val raw: ByteArray,
        val standIn: Boolean,
    )

    /** Sends the client's query upstream and checks the answer. */
    private suspend fun exchange(step: Step.Pending): Exchanged {
        // RFC 8484 section 4.1: use id 0 so HTTP caches can share answers. The client's id goes back on the reply.
        val answer = upstream.answer(withId(step.packet.payload, 0))
        return Exchanged(checked(answer.bytes, step.query.questions.single()), answer.bytes, answer.standIn)
    }

    /** Parses an upstream answer and checks that it answers [question]. */
    private fun checked(
        raw: ByteArray,
        question: DnsQuestion,
    ): DnsMessage {
        val response = DnsMessage.parse(raw) ?: throw IOException("Malformed upstream answer")
        if (!response.isResponse || !sameQuestion(response, question)) throw IOException("Upstream answered another question")
        return response
    }

    private fun capTtl(record: DnsRecord): DnsRecord = if (record.ttl <= PAUSED_TTL) record else record.copy(ttl = PAUSED_TTL)

    /** Asks upstream for the rewrite target, caches it, and answers with the CNAME. [handle] found no cached target. */
    private suspend fun rewrite(
        query: DnsMessage,
        target: String,
    ): ByteArray {
        val targetQuestion = targetQuestion(query, target)
        val generation = cache.generation
        val answer = upstream.answer(targetQuery(targetQuestion))
        val response = checked(answer.bytes, targetQuestion)
        if (answer.standIn) return fit(query, DnsResponses.rewrite(query, target, shortTtls(response)), null)
        cache.put(AnswerCache.keyFor(targetQuestion), response, answer.bytes, generation)
        return fit(query, DnsResponses.rewrite(query, target, response), null)
    }

    private fun targetQuestion(
        query: DnsMessage,
        target: String,
    ): DnsQuestion {
        val q = query.questions.single()
        return DnsQuestion(target, q.type, q.dnsClass)
    }

    private fun targetQuery(question: DnsQuestion): ByteArray = DnsMessage(0, DnsFlags.RD, listOf(question)).toByteArray()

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

        /** Longest TTL of an answer forwarded while paused, or standing in for the user's server, in seconds. */
        const val PAUSED_TTL = 30L

        /** Largest DNS payload in one tunnel packet: MTU minus IPv6 and UDP headers. */
        const val MAX_UDP_PAYLOAD = TunnelConfig.MTU - 40 - 8

        /** The client's UDP buffer: 512 without EDNS, else its advertised size (RFC 6891), at most [MAX_UDP_PAYLOAD]. */
        fun udpLimit(query: DnsMessage): Int {
            val opt = query.additionals.firstOrNull { it.type == DnsType.OPT } ?: return CLASSIC_UDP_LIMIT
            return opt.dnsClass.coerceIn(CLASSIC_UDP_LIMIT, MAX_UDP_PAYLOAD)
        }

        /** True when the wire-format [message] has rcode SERVFAIL. */
        fun isServfail(message: ByteArray): Boolean = message.size >= 4 && message[3].toInt() and DnsFlags.RCODE_MASK == DnsRcode.SERVFAIL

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

package com.ghadd.core.dns

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Builds answers to a client's query (decision 0022). Every answer echoes the query id, opcode,
 * questions and the RD and CD flags, and sets RA. The client's EDNS OPT record is never echoed.
 */
object DnsResponses {
    /** TTL of synthesized block answers and of the SOA in negative answers. */
    const val BLOCK_TTL = 60L

    private const val SOA_HOST = "ghadd.invalid"
    private const val MAX_CHAIN = 8
    private val unspecified4 = InetAddress.getByAddress(ByteArray(4)) as Inet4Address
    private val unspecified6 = Inet6Address.getByAddress(null, ByteArray(16), -1)

    /** Answer for [decision] about the question of [query], which must have exactly one. */
    fun block(
        query: DnsMessage,
        decision: Decision.Block,
    ): DnsMessage {
        if (decision.answer == BlockAnswer.NXDOMAIN) return nxdomain(query)
        val q = query.questions.single()
        val data =
            when {
                q.dnsClass != DnsClass.IN -> null
                q.type == DnsType.A -> RecordData.A(unspecified4)
                q.type == DnsType.AAAA -> RecordData.Aaaa(unspecified6)
                else -> null
            }
        if (data == null) return nodata(query)
        return response(query, DnsRcode.NOERROR, answers = listOf(DnsRecord(q.name, q.type, DnsClass.IN, BLOCK_TTL, data)))
    }

    /** The name does not exist. Carries an SOA so the client caches the answer for [BLOCK_TTL]. */
    fun nxdomain(query: DnsMessage): DnsMessage = response(query, DnsRcode.NXDOMAIN, authorities = soa(query))

    /** The name exists but has no records of the asked type. */
    fun nodata(query: DnsMessage): DnsMessage = response(query, DnsRcode.NOERROR, authorities = soa(query))

    /** For upstream failures: the client may retry. */
    fun servfail(query: DnsMessage): DnsMessage = response(query, DnsRcode.SERVFAIL)

    /** For queries the filter cannot decide, such as zero or several questions. */
    fun formErr(query: DnsMessage): DnsMessage = response(query, DnsRcode.FORMERR)

    /**
     * Answers the query's name with a CNAME to [target], followed by the records [upstream] gave
     * for the target (its CNAME chain and the records of the asked type). All TTLs are the minimum
     * upstream TTL. [upstream] must answer (target, same type); otherwise the client gets SERVFAIL.
     * [query] must have exactly one question, as for [block].
     */
    fun rewrite(
        query: DnsMessage,
        target: String,
        upstream: DnsMessage,
    ): DnsMessage {
        val q = query.questions.single()
        val asked = upstream.questions.singleOrNull()
        val matches = asked != null && sameName(asked.name, target) && asked.type == q.type
        if (!upstream.isResponse || upstream.rcode != DnsRcode.NOERROR || !matches) return servfail(query)
        val records = mutableListOf<DnsRecord>()
        var owner = target
        var hops = 0
        while (hops++ < MAX_CHAIN) {
            val cname = upstream.answers.firstOrNull { it.type == DnsType.CNAME && sameName(it.name, owner) } ?: break
            records += cname
            owner = (cname.data as RecordData.Cname).target
        }
        if (q.type != DnsType.CNAME) records += upstream.answers.filter { it.type == q.type && sameName(it.name, owner) }
        val ttl = records.minOfOrNull { it.ttl } ?: BLOCK_TTL
        val head = DnsRecord(q.name, DnsType.CNAME, DnsClass.IN, ttl, RecordData.Cname(target))
        return response(query, DnsRcode.NOERROR, answers = listOf(head) + records.map { it.copy(ttl = ttl) })
    }

    private fun response(
        query: DnsMessage,
        rcode: Int,
        answers: List<DnsRecord> = emptyList(),
        authorities: List<DnsRecord> = emptyList(),
    ): DnsMessage {
        val echoed = query.flags and (DnsFlags.OPCODE_MASK or DnsFlags.RD or DnsFlags.CD)
        return DnsMessage(query.id, DnsFlags.QR or DnsFlags.RA or echoed or rcode, query.questions, answers, authorities)
    }

    // RFC 2308: resolvers cache a negative answer for min(SOA TTL, SOA minimum).
    private fun soa(query: DnsMessage): List<DnsRecord> {
        val owner = query.questions.firstOrNull()?.name ?: ""
        val host = DnsWriter.encodeName(SOA_HOST)
        val mailbox = DnsWriter.encodeName("hostmaster.$SOA_HOST")
        val numbers = longArrayOf(1, 1800, 900, 604800, BLOCK_TTL)
        val data = ByteArray(host.size + mailbox.size + 20)
        host.copyInto(data)
        mailbox.copyInto(data, host.size)
        numbers.forEachIndexed { i, n ->
            val at = host.size + mailbox.size + i * 4
            for (b in 0 until 4) data[at + b] = (n ushr (24 - 8 * b)).toByte()
        }
        return listOf(DnsRecord(owner, DnsType.SOA, DnsClass.IN, BLOCK_TTL, RecordData.Raw(data)))
    }

    private fun sameName(
        a: String,
        b: String,
    ) = normalizeName(a) == normalizeName(b)
}

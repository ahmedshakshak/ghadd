package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.DomainHash
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.RecordData

/**
 * Small LRU cache of upstream answers that honors TTLs. Thread safe.
 * It sits after the filter: a cached name is still checked against the lists on every query.
 *
 * Serve stale (RFC 8767, phone review item 26): for [STALE_SECONDS] after its TTL an entry still
 * answers at once, with every TTL set to [STALE_TTL_SECONDS], and asks for one refresh in the
 * background. A refresh asked for is not asked again for [STALE_TTL_SECONDS], so a failed one
 * does not repeat on every query.
 */
internal class AnswerCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long,
) {
    /** What makes two queries share an answer. EDNS and DNSSEC bits change what upstream returns. */
    data class Key(
        val name: String,
        val type: Int,
        val dnsClass: Int,
        val checkingDisabled: Boolean,
        val edns: Boolean,
        val dnssecOk: Boolean,
    )

    /**
     * A cached answer with TTLs capped at [MAX_TTL_SECONDS] and lowered by its age, or all set to
     * [STALE_TTL_SECONDS] when [stale]. [raw] is the upstream bytes with the same TTLs, or null if
     * they cannot be rewritten. [refresh] asks the caller to fetch the entry again in the background.
     */
    class Hit(
        val message: DnsMessage,
        val raw: ByteArray?,
        val stale: Boolean = false,
        val refresh: Boolean = false,
    )

    private class Entry(
        val message: DnsMessage,
        val raw: ByteArray,
        val storedAt: Long,
        val ttlSeconds: Long,
    ) {
        /** Wall-clock time from which a stale hit asks for the next refresh. */
        var refreshFrom: Long = 0
    }

    private val entries =
        object : LinkedHashMap<Key, Entry>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>): Boolean = size > maxEntries
        }

    @Synchronized
    fun get(key: Key): Hit? {
        val entry = entries[key] ?: return null
        val now = clock()
        val age = (now - entry.storedAt) / 1000
        if (age >= entry.ttlSeconds + STALE_SECONDS) {
            entries.remove(key)
            return null
        }
        if (age >= entry.ttlSeconds) return stale(entry, now)
        val message = entry.message
        return Hit(
            message.copy(
                answers = message.answers.map { it.aged(age) },
                authorities = message.authorities.map { it.aged(age) },
                additionals = message.additionals.map { it.aged(age) },
            ),
            // The raw bytes are sent when the re-encoded answer is too large; their TTLs must age too (review 2026-12-16).
            DnsMessage.withTtls(entry.raw) { aged(it, age) },
        )
    }

    private fun stale(
        entry: Entry,
        now: Long,
    ): Hit {
        val refresh = now >= entry.refreshFrom
        if (refresh) entry.refreshFrom = now + STALE_TTL_SECONDS * 1000
        val message = entry.message
        return Hit(
            message.copy(
                answers = message.answers.map { it.staleTtl() },
                authorities = message.authorities.map { it.staleTtl() },
                additionals = message.additionals.map { it.staleTtl() },
            ),
            DnsMessage.withTtls(entry.raw) { STALE_TTL_SECONDS },
            stale = true,
            refresh = refresh,
        )
    }

    /**
     * Stores [message] if it may be cached: NOERROR or NXDOMAIN, not truncated, with a TTL above zero.
     * An answer asked for before the last [clear] ([generation] differs) is dropped: it may come from
     * the server the user just left (decision 0048).
     */
    @Synchronized
    fun put(
        key: Key,
        message: DnsMessage,
        raw: ByteArray,
        generation: Long = this.generation,
    ) {
        if (generation != this.generation) return
        val ttl = cacheTtl(message) ?: return
        entries[key] = Entry(message, raw, clock(), ttl)
    }

    /** Counts [clear] calls. Read it before asking upstream and pass it to [put]. */
    @Volatile var generation: Long = 0
        private set

    /** Forgets every answer, for example after the user chose another DNS server (decision 0048). */
    @Synchronized
    fun clear() {
        entries.clear()
        generation++
    }

    @get:Synchronized
    val size: Int get() = entries.size

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1024

        /** Upper bound, so a list change or a moved host never waits on a day-long TTL in our cache. */
        const val MAX_TTL_SECONDS = 3600L

        /** How long after its TTL an entry may still be served stale. */
        const val STALE_SECONDS = 3600L

        /** TTL of a stale answer (RFC 8767 section 4). Apps ask again after it, and get the refreshed answer. */
        const val STALE_TTL_SECONDS = 30L

        fun keyFor(query: DnsMessage): Key {
            val q = query.questions.single()
            val opt = query.additionals.firstOrNull { it.type == DnsType.OPT }
            return Key(
                name = DomainHash.normalizeQuery(q.name),
                type = q.type,
                dnsClass = q.dnsClass,
                checkingDisabled = query.flags and DnsFlags.CD != 0,
                edns = opt != null,
                // RFC 6891: the DO bit is the top bit of the 16 flag bits in the OPT TTL field.
                dnssecOk = opt != null && opt.ttl and 0x8000L != 0L,
            )
        }

        fun keyFor(question: DnsQuestion): Key =
            Key(DomainHash.normalizeQuery(question.name), question.type, question.dnsClass, false, false, false)

        /** Seconds [message] may be cached, or null. Negative answers use the SOA minimum (RFC 2308). */
        fun cacheTtl(message: DnsMessage): Long? {
            if (!message.isResponse || message.truncated) return null
            if (message.rcode != DnsRcode.NOERROR && message.rcode != DnsRcode.NXDOMAIN) return null
            var ttl = Long.MAX_VALUE
            for (record in message.answers + message.authorities) {
                ttl = minOf(ttl, record.ttl)
                if (record.type == DnsType.SOA) soaMinimum(record)?.let { ttl = minOf(ttl, it) }
            }
            if (ttl == Long.MAX_VALUE || ttl <= 0) return null
            return minOf(ttl, MAX_TTL_SECONDS)
        }

        // SOA RDATA ends with five 32-bit numbers; MINIMUM is the last (RFC 1035 section 3.3.13).
        private fun soaMinimum(record: DnsRecord): Long? {
            val bytes = (record.data as? RecordData.Raw)?.bytes ?: return null
            if (bytes.size < 20) return null
            var value = 0L
            for (i in bytes.size - 4 until bytes.size) value = (value shl 8) or (bytes[i].toLong() and 0xff)
            return value
        }

        private fun DnsRecord.aged(age: Long): DnsRecord = if (type == DnsType.OPT) this else copy(ttl = aged(ttl, age))

        private fun DnsRecord.staleTtl(): DnsRecord = if (type == DnsType.OPT) this else copy(ttl = STALE_TTL_SECONDS)

        /** A served TTL never outlives the cache's own bound, so it is capped like the entry, then aged. */
        private fun aged(
            ttl: Long,
            age: Long,
        ): Long = maxOf(0L, minOf(ttl, MAX_TTL_SECONDS) - age)
    }
}

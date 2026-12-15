package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.random.Random

/** Random, truncated and mutated input must never make the public parse API throw. */
class DnsFuzzTest {
    private val seeds =
        listOf(
            DnsFixtures.QUERY_A,
            DnsFixtures.QUERY_HTTPS,
            DnsFixtures.RESPONSE_CNAME_CHAIN,
            DnsFixtures.RESPONSE_HTTPS,
            DnsFixtures.RESPONSE_SAFESEARCH_AAAA,
        ).map(::hex)

    @Test
    fun `random bytes never throw`() {
        val random = Random(20261215)
        repeat(20_000) { assertRoundTrip(random.nextBytes(random.nextInt(0, 300))) }
    }

    @Test
    fun `random headers over a real body never throw`() {
        val random = Random(7)
        repeat(20_000) {
            val bytes = seeds[it % seeds.size].copyOf()
            random.nextBytes(bytes, 0, 12)
            assertRoundTrip(bytes)
        }
    }

    @Test
    fun `truncated and mutated real messages never throw`() {
        val random = Random(42)
        repeat(50_000) {
            val seed = seeds[it % seeds.size]
            val bytes = seed.copyOf(random.nextInt(0, seed.size + 8))
            if (bytes.isNotEmpty()) repeat(random.nextInt(0, 4)) { bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() }
            assertRoundTrip(bytes)
        }
    }

    /** Parsing never throws; whatever parses must also encode and parse back to the same message. */
    private fun assertRoundTrip(bytes: ByteArray) {
        val message = DnsMessage.parse(bytes) ?: return
        assertEquals(message, DnsMessage.parse(message.toByteArray()))
    }
}

package com.ghadd.core.dns

import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The steps `feature:vpn` runs for one tunnel packet, with the upstream call replaced by a fixture. */
class TunnelFlowTest {
    private val engine = FilterEngine(DomainMatcher(emptyList()), TestData.safeSearch)
    private val settings = FilterSettings(genderTarget = GenderTarget.BOTH)

    @Test
    fun `a Google query on IPv4 comes back rewritten to safe search`() {
        val packet = (PacketCodec.parse(hex(PacketFixtures.V4_QUERY)) as PacketParseResult.Udp).packet
        val query = requireNotNull(DnsMessage.parse(packet.payload))
        val question = query.questions.single()

        val decision = engine.decide(question, settings) as Decision.Rewrite
        assertEquals(DnsQuestion("forcesafesearch.google.com", DnsType.A), DnsQuestion(decision.target, question.type))
        val upstream = requireNotNull(DnsMessage.parse(hex(DnsFixtures.RESPONSE_SAFESEARCH_A)))
        val answer = DnsResponses.rewrite(query, decision.target, upstream)
        val out = PacketCodec.build(packet.reply(answer.toByteArray()))

        val reply = (PacketCodec.parse(out) as PacketParseResult.Udp).packet
        assertArrayEquals(packet.sourceAddress, reply.destinationAddress)
        assertEquals(packet.sourcePort, reply.destinationPort)
        assertEquals(answer, DnsMessage.parse(reply.payload))
        assertEquals(DnsEvent(5, "www.google.com", DnsType.A, DecisionKind.REWRITE, "google", null), DnsEvent.of(5, question, decision))
    }
}

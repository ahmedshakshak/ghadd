package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DnsEventTest {
    private val question = DnsQuestion("Ads.Example.", DnsType.AAAA)

    @Test
    fun `block events carry list and category`() {
        val event = DnsEvent.of(1_000, question, Decision.Block("hagezi-multi-normal", Categories.ADS))
        assertEquals(DnsEvent(1_000, "ads.example", DnsType.AAAA, DecisionKind.BLOCK, "hagezi-multi-normal", Categories.ADS), event)
        assertTrue(event.isAd)
    }

    @Test
    fun `rewrite events carry the rule id`() {
        val event = DnsEvent.of(2, question, Decision.Rewrite("restrict.youtube.com", "youtube"))
        assertEquals(DecisionKind.REWRITE, event.kind)
        assertEquals("youtube", event.listId)
        assertEquals(null, event.category)
        assertFalse(event.isAd)
    }

    @Test
    fun `forward events carry no list`() {
        assertEquals(
            DnsEvent(3, "ads.example", DnsType.AAAA, DecisionKind.FORWARD, null, null),
            DnsEvent.of(3, question, Decision.Forward()),
        )
    }

    @Test
    fun `observed forward events carry the observe list and count as ads`() {
        val event = DnsEvent.of(4, question, Decision.Forward("ad-sdk-hints", Categories.ADS))
        assertEquals(DnsEvent(4, "ads.example", DnsType.AAAA, DecisionKind.FORWARD, "ad-sdk-hints", Categories.ADS), event)
        assertTrue(event.isAd)
    }

    @Test
    fun `allowed forward events name the allow list`() {
        val event = DnsEvent.of(5, question, Decision.Forward(allowedBy = UserAllow.LIST_ID))
        assertEquals(DnsEvent(5, "ads.example", DnsType.AAAA, DecisionKind.FORWARD, null, null, UserAllow.LIST_ID), event)
        assertFalse(event.isAd)
    }
}

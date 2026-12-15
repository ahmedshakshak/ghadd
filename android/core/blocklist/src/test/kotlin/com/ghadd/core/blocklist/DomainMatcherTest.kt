package com.ghadd.core.blocklist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DomainMatcherTest {
    private val matcher =
        DomainMatcher(
            blockLists =
                listOf(
                    BlockList("ads", "ads", GhblWriter.setOf("doubleclick.net", "tracker.example.org")),
                    BlockList("adult", "adult", GhblWriter.setOf("bad.com")),
                ),
            allowLists = listOf(AllowList("allow", GhblWriter.setOf("ok.bad.com", "example.org"))),
        )

    @Test
    fun `blocks the name and its subdomains`() {
        val expected = MatchResult.Blocked("ads", "ads")
        assertEquals(expected, matcher.match("doubleclick.net"))
        assertEquals(expected, matcher.match("googleads.g.doubleclick.net"))
    }

    @Test
    fun `reports the category of the matching list`() = assertEquals(MatchResult.Blocked("adult", "adult"), matcher.match("www.bad.com"))

    @Test
    fun `does not match a parent of a listed name`() = assertEquals(MatchResult.NotListed, matcher.match("net"))

    @Test
    fun `does not match on a partial label`() = assertEquals(MatchResult.NotListed, matcher.match("notdoubleclick.net"))

    @Test
    fun `allow beats block even when the block is more specific`() {
        assertEquals(MatchResult.Allowed("allow"), matcher.match("ok.bad.com"))
        assertEquals(MatchResult.Allowed("allow"), matcher.match("x.tracker.example.org"))
    }

    @Test
    fun `unlisted names and invalid names are NotListed`() {
        assertEquals(MatchResult.NotListed, matcher.match("www.google.com"))
        assertEquals(MatchResult.NotListed, matcher.match(""))
        assertEquals(MatchResult.NotListed, matcher.match("1.2.3.4"))
    }

    @Test
    fun `ignores case and trailing dot`() {
        assertEquals(MatchResult.Blocked("ads", "ads"), matcher.match("DoubleClick.NET."))
    }

    @Test
    fun `works with no allow lists`() = assertEquals(MatchResult.NotListed, DomainMatcher(emptyList()).match("a.com"))
}

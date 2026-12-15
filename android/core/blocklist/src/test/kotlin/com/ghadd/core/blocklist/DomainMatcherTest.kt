package com.ghadd.core.blocklist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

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

    @ParameterizedTest
    @ValueSource(strings = ["a b.bad.com", "café.bad.com", "x:y.bad.com", "a\\.b.bad.com", "a..bad.com", "\u00e9.bad.com."])
    fun `a label the list format would reject does not hide a blocked parent`(name: String) {
        assertEquals(MatchResult.Blocked("adult", "adult"), matcher.match(name))
    }

    @Test
    fun `a bad label under an allowed name is still allowed`() {
        assertEquals(MatchResult.Allowed("allow"), matcher.match("x y.ok.bad.com"))
    }

    @Test
    fun `a bad label that only looks like a listed name does not match`() {
        assertEquals(MatchResult.NotListed, matcher.match("bad.com x"))
        assertEquals(MatchResult.NotListed, matcher.match("bad.com:443"))
    }

    @Test
    fun `strips only one trailing dot`() {
        assertEquals(MatchResult.NotListed, matcher.match("bad.com.."))
        assertEquals(MatchResult.NotListed, matcher.match("."))
    }

    @Test
    fun `query normalization lowercases ASCII only and never rejects`() {
        assertEquals("a b.bad.com", DomainHash.normalizeQuery("A B.Bad.COM."))
        assertEquals("École.fr", DomainHash.normalizeQuery("ÉCOLE.FR"))
        assertEquals("1.2.3.4", DomainHash.normalizeQuery("1.2.3.4"))
        assertEquals("", DomainHash.normalizeQuery("."))
    }

    private val withObserve =
        DomainMatcher(
            blockLists = listOf(BlockList("adult", "adult", GhblWriter.setOf("bad.com", "ads.bad.com"))),
            allowLists = listOf(AllowList("allow", GhblWriter.setOf("ok.adsdk.example"))),
            observeLists = listOf(ObserveList("ad-sdk-hints", "ads", GhblWriter.setOf("adsdk.example", "bad.com"))),
        )

    @Test
    fun `observe lists report a match without blocking it`() {
        val expected = MatchResult.Observed("ad-sdk-hints", "ads")
        assertEquals(expected, withObserve.match("adsdk.example"))
        assertEquals(expected, withObserve.match("Cdn.AdSdk.Example."))
    }

    @Test
    fun `block beats observe even when the observe entry is more specific`() {
        assertEquals(MatchResult.Blocked("adult", "adult"), withObserve.match("bad.com"))
        assertEquals(MatchResult.Blocked("adult", "adult"), withObserve.match("x.ads.bad.com"))
    }

    @Test
    fun `allow beats observe`() = assertEquals(MatchResult.Allowed("allow"), withObserve.match("a.ok.adsdk.example"))

    @Test
    fun `observe lists do not change other names`() = assertEquals(MatchResult.NotListed, withObserve.match("example"))

    @Test
    fun `works with no allow lists`() = assertEquals(MatchResult.NotListed, DomainMatcher(emptyList()).match("a.com"))
}

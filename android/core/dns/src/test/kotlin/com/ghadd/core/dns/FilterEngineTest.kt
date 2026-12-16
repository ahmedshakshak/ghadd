package com.ghadd.core.dns

import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.YouTubeRestriction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class FilterEngineTest {
    private val moderate = FilterSettings(genderTarget = GenderTarget.WOMEN)
    private val strict = moderate.copy(youTubeRestriction = YouTubeRestriction.STRICT)

    private val engine =
        FilterEngine(
            DomainMatcher(
                blockLists =
                    listOf(
                        TestLists.block("hagezi-nsfw", "adult", "bad.com"),
                        TestLists.block("ut1-dating", "dating", "dating.example"),
                        TestLists.block("hagezi-doh", "bypass", "dns.google", "cloudflare-dns.com"),
                        TestLists.block("hagezi-nosafesearch", "unsafe-search", "google.com"),
                        TestLists.block("hagezi-multi-normal", "ads", "doubleclick.net"),
                    ),
                allowLists = listOf(TestLists.allow("marriage-apps-allow", "halal.dating.example", "use-application-dns.net")),
                observeLists = listOf(TestLists.observe("ad-sdk-hints", "ads", "applovin.com", "doubleclick.net", "bad.com")),
            ),
            TestData.safeSearch,
        )

    private fun decide(
        name: String,
        type: Int = DnsType.A,
        settings: FilterSettings = moderate,
    ) = engine.decide(DnsQuestion(name, type), settings)

    @Test
    fun `forwards names on no list`() {
        assertEquals(Decision.Forward(), decide("www.example.org"))
        assertEquals(Decision.Forward(), decide("www.example.org", DnsType.HTTPS))
    }

    @Test
    fun `blocks a listed name and its subdomains`() {
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("bad.com"))
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("cdn.www.bad.com", DnsType.AAAA))
        assertEquals(Decision.Block("hagezi-multi-normal", "ads"), decide("ad.doubleclick.net"))
    }

    @Test
    fun `allow beats block`() {
        assertEquals(Decision.Block("ut1-dating", "dating"), decide("www.dating.example"))
        assertEquals(Decision.Forward(allowedBy = "marriage-apps-allow"), decide("halal.dating.example"))
        assertEquals(Decision.Forward(allowedBy = "marriage-apps-allow"), decide("api.halal.dating.example"))
    }

    @Test
    fun `ignores case and a trailing dot`() {
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("WWW.Bad.COM."))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com", "google"), decide("WWW.GOOGLE.COM."))
    }

    @Test
    fun `answers bypass blocks with NXDOMAIN and others with an unspecified address`() {
        val doh = decide("dns.google") as Decision.Block
        assertEquals(Categories.BYPASS, doh.category)
        assertEquals(BlockAnswer.NXDOMAIN, doh.answer)
        assertEquals(BlockAnswer.UNSPECIFIED_ADDRESS, (decide("bad.com") as Decision.Block).answer)
    }

    @ParameterizedTest
    @ValueSource(strings = ["www.google.com", "google.com", "www.google.co.uk", "google.com.sa"])
    fun `rewrites Google before checking lists`(host: String) {
        assertEquals(Decision.Rewrite("forcesafesearch.google.com", "google"), decide(host))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com", "google"), decide(host, DnsType.AAAA))
    }

    @Test
    fun `rewrites YouTube to moderate or strict`() {
        assertEquals(Decision.Rewrite("restrictmoderate.youtube.com", "youtube"), decide("www.youtube.com"))
        assertEquals(Decision.Rewrite("restrict.youtube.com", "youtube"), decide("www.youtube.com", settings = strict))
        assertEquals(Decision.Rewrite("forcesafesearch.google.com", "google"), decide("www.google.com", settings = strict))
    }

    @Test
    fun `matches safe-search hosts exactly`() {
        assertEquals(Decision.Forward(), decide("youtube.com"))
        assertEquals(Decision.Block("hagezi-nosafesearch", "unsafe-search"), decide("images.google.com"))
    }

    @ParameterizedTest
    @ValueSource(ints = [DnsType.HTTPS, DnsType.SVCB])
    fun `answers HTTPS and SVCB for rewritten hosts with NODATA`(type: Int) {
        val decision = decide("www.youtube.com", type) as Decision.Block
        assertEquals(Decision.Block(BuiltInBlocks.SAFE_SEARCH_HINTS, Categories.UNSAFE_SEARCH), decision)
        assertEquals(BlockAnswer.UNSPECIFIED_ADDRESS, decision.answer)
    }

    @Test
    fun `answers the Firefox DoH canary with NXDOMAIN even when allowed`() {
        val decision = decide("Use-Application-DNS.net.") as Decision.Block
        assertEquals(Decision.Block(BuiltInBlocks.DOH_CANARY, Categories.BYPASS), decision)
        assertEquals(BlockAnswer.NXDOMAIN, decision.answer)
        assertEquals(Decision.Forward(allowedBy = "marriage-apps-allow"), decide("www.use-application-dns.net"))
    }

    @Test
    fun `answers DDR with NXDOMAIN`() {
        assertEquals(Decision.Block(BuiltInBlocks.DDR, Categories.BYPASS), decide("_dns.resolver.arpa", DnsType.SVCB))
        assertEquals(Decision.Block(BuiltInBlocks.DDR, Categories.BYPASS), decide("_DNS.resolver.arpa"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["a b.bad.com", "café.bad.com", "x:y.bad.com", "a\\.b.bad.com"])
    fun `odd labels do not hide a blocked parent`(name: String) = assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide(name))

    @Test
    fun `forwards an observed name and names its observe list`() {
        assertEquals(Decision.Forward("ad-sdk-hints", "ads"), decide("ms.applovin.com"))
        assertEquals(Decision.Forward("ad-sdk-hints", "ads"), decide("applovin.com", DnsType.HTTPS))
    }

    @Test
    fun `block and safe search beat observe`() {
        assertEquals(Decision.Block("hagezi-multi-normal", "ads"), decide("ad.doubleclick.net"))
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("bad.com"))
    }

    private val allowed = moderate.copy(allowedDomains = setOf("cdn.bad.com", "dns.google", "www.youtube.com"))

    @Test
    fun `the user's allowed domains beat block lists, with their subdomains`() {
        assertEquals(Decision.Forward(allowedBy = UserAllow.LIST_ID), decide("cdn.bad.com", settings = allowed))
        assertEquals(Decision.Forward(allowedBy = UserAllow.LIST_ID), decide("img.cdn.bad.com", settings = allowed))
        assertEquals(Decision.Forward(allowedBy = UserAllow.LIST_ID), decide("DNS.Google.", settings = allowed))
        // The parent and siblings of an allowed name stay blocked.
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("bad.com", settings = allowed))
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), decide("www.bad.com", settings = allowed))
    }

    @Test
    fun `the user's allowed domains do not undo safe search or built-in protections`() {
        val withCanary = allowed.copy(allowedDomains = allowed.allowedDomains + "use-application-dns.net")
        assertEquals(Decision.Rewrite("restrictmoderate.youtube.com", "youtube"), decide("www.youtube.com", settings = withCanary))
        assertEquals(Decision.Block(BuiltInBlocks.DOH_CANARY, Categories.BYPASS), decide("use-application-dns.net", settings = withCanary))
    }

    @Test
    fun `user allow matching`() {
        val domains = setOf("example.com")
        assertEquals(true, UserAllow.matches(domains, "example.com"))
        assertEquals(true, UserAllow.matches(domains, "a.b.example.com"))
        assertEquals(false, UserAllow.matches(domains, "myexample.com"))
        assertEquals(false, UserAllow.matches(domains, "com"))
        assertEquals(false, UserAllow.matches(emptySet(), "example.com"))
        assertEquals("example.com", UserAllow.normalize(" Example.COM. "))
        assertEquals(null, UserAllow.normalize(" . "))
    }

    // CNAME cloaking (review 2026-12-16): an unlisted name that points at a listed one.
    @Test
    fun `a blocked CNAME target blocks the chain`() {
        assertEquals(Decision.Block("hagezi-nsfw", "adult"), engine.cnameBlock(listOf("edge.example.net", "cdn.bad.com."), moderate))
        assertEquals(Decision.Block("hagezi-doh", "bypass"), engine.cnameBlock(listOf("DNS.Google"), moderate))
    }

    @Test
    fun `unlisted, allowed and observed CNAME targets do not block`() {
        assertEquals(null, engine.cnameBlock(emptyList(), moderate))
        assertEquals(null, engine.cnameBlock(listOf("edge.example.net", "applovin.com"), moderate))
        assertEquals(null, engine.cnameBlock(listOf("api.halal.dating.example"), moderate))
        assertEquals(null, engine.cnameBlock(listOf("cdn.bad.com"), moderate.copy(allowedDomains = setOf("bad.com"))))
    }
}

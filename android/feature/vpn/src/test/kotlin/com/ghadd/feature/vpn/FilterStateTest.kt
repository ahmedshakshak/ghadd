package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblWriter
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.data.LoadedLists
import com.ghadd.core.dns.Decision
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.SafeSearchRule
import com.ghadd.core.dns.SafeSearchRules
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.YouTubeRestriction
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilterStateTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val manifest = Manifest(1, "2026-12-15T00:00:00Z", emptyList())
    private val bundled = SafeSearchRules(listOf(SafeSearchRule("bundled", "safe.example", hosts = listOf("search.example"))))

    private fun lists(
        vararg blocked: String,
        safeSearchJson: String? = null,
    ): LoadedLists {
        val file = safeSearchJson?.let { tmp.newFile().apply { writeText(it) } }
        val matcher = DomainMatcher(listOf(BlockList("list", "adult", GhblWriter.setOf(*blocked))))
        return LoadedLists(matcher, if (file == null) null else manifest, file, setOf("list"))
    }

    private fun FilterSnapshot.decide(name: String) = engine.decide(DnsQuestion(name, DnsType.A), settings)

    @Test
    fun bundledSafeSearchRulesParse() {
        val rules = TestDns.safeSearch.rules.map { it.id }
        assertTrue("google" in rules)
        assertTrue("youtube" in rules)
    }

    @Test
    fun firstRunUsesBundledSafeSearchAndBuiltInsOnly() {
        val empty = FilterSnapshot.empty(bundled)
        assertTrue(empty.isFirstRun)
        assertEquals(Decision.Rewrite("safe.example", "bundled"), empty.decide("search.example"))
        assertTrue(empty.decide("use-application-dns.net") is Decision.Block)
        assertEquals(Decision.Forward(), empty.decide("bad.com"))
    }

    @Test
    fun loaderUsesInstalledSafeSearchAndKeepsPreviousRulesWhenItIsBroken() =
        runBlocking {
            val installed = """{"version":1,"rules":[{"id":"inst","target":"t.example","hosts":["s.example"]}]}"""
            val loader = FilterLoader({ lists("bad.com", safeSearchJson = installed) }, bundled)
            val first = loader.load(null, null)
            assertFalse(first.isFirstRun)
            assertEquals(Decision.Rewrite("t.example", "inst"), first.decide("s.example"))
            assertTrue(first.decide("www.bad.com") is Decision.Block)

            val broken = FilterLoader({ lists("bad.com", safeSearchJson = "{nope") }, bundled)
            assertEquals(Decision.Rewrite("t.example", "inst"), broken.load(null, first).decide("s.example"))
            assertEquals(Decision.Rewrite("safe.example", "bundled"), broken.load(null, null).decide("search.example"))
        }

    @Test
    fun reloaderRebuildsOnSettingsChangeAndOnReloadRequest() =
        runBlocking {
            var blocked = "one.example"
            val loader = FilterLoader({ lists(blocked) }, bundled)
            val holder = FilterHolder(FilterSnapshot.empty(bundled))
            val settings = MutableStateFlow<FilterSettings?>(null)
            val reloads = MutableStateFlow(0)
            val loaded = MutableStateFlow(0)
            val job =
                launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                    FilterReloader(settings, reloads, loader, holder) { loaded.value++ }.run()
                }

            suspend fun awaitLoads(n: Int) = withTimeout(5_000) { while (loaded.value < n) yield() }

            awaitLoads(1)
            assertTrue(holder.snapshot.decide("one.example") is Decision.Block)

            settings.value = FilterSettings(genderTarget = GenderTarget.WOMEN, youTubeRestriction = YouTubeRestriction.STRICT)
            awaitLoads(2)
            assertEquals(YouTubeRestriction.STRICT, holder.snapshot.settings.youTubeRestriction)

            blocked = "two.example"
            reloads.value = 1
            awaitLoads(3)
            assertTrue(holder.snapshot.decide("two.example") is Decision.Block)
            assertEquals(Decision.Forward(), holder.snapshot.decide("one.example"))
            job.cancel()
        }

    @Test
    fun tunnelRoutesAreHostRoutesToValidAddresses() {
        val all = TunnelConfig.DOH_RESOLVER_IPS + listOf(TunnelConfig.IPV4_DNS, TunnelConfig.IPV6_DNS)
        assertEquals(all.size, all.toSet().size)
        for (ip in all) {
            val address = BootstrapDns.ipLiteral(ip)
            assertEquals(if (TunnelConfig.isIpv6(ip)) 16 else 4, address.address.size)
            assertEquals(address.address.size * 8, TunnelConfig.hostPrefix(ip))
        }
        for (endpoint in DohEndpoints.DEFAULT) {
            assertTrue(endpoint.bootstrapIps.all { it in TunnelConfig.DOH_RESOLVER_IPS })
        }
    }

    @Test
    fun snapshotCarriesMissingListsAndTheBypassSetting() =
        runBlocking {
            val settings = FilterSettings(GenderTarget.BOTH, filterBypassApps = setOf("com.example.bank"))
            val loaded = lists("bad.com").let { LoadedLists(it.matcher, manifest, null, setOf("list"), missingLists = setOf("hagezi-pro")) }
            val snapshot = FilterLoader({ loaded }, bundled).load(settings, null)
            assertEquals(setOf("hagezi-pro"), snapshot.missingLists)
            assertEquals(setOf("com.example.bank"), snapshot.settings.filterBypassApps)
        }

    private fun snapshot(vararg blockLists: String) =
        FilterSnapshot.empty(SafeSearchRules.EMPTY).let {
            FilterSnapshot(it.engine, it.safeSearch, it.settings, blockLists.size, isFirstRun = false, blockLists = blockLists.toSet())
        }

    /** Decision 0044: a new network, so Android forgets answers it cached before the change. */
    @Test
    fun aChangedSetOfBlockListsAsksForAFreshDnsCache() {
        assertTrue(snapshot("nsfw", "app-facebook").blocksChangedFrom(snapshot("nsfw")))
        assertTrue(snapshot("nsfw").blocksChangedFrom(snapshot("nsfw", "app-facebook")))
        assertFalse(snapshot("nsfw").blocksChangedFrom(snapshot("nsfw")))
        // The first load after a start: the tunnel is new already.
        assertFalse(snapshot("nsfw").blocksChangedFrom(null))
    }

    @Test
    fun theLoaderKeepsTheBlockListIds() =
        runBlocking {
            val loader = FilterLoader({ lists("bad.example") }, bundled)
            assertEquals(setOf("list"), loader.load(null, null).blockLists)
        }
}

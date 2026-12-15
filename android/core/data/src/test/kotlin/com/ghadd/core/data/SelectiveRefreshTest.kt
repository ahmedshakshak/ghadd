package com.ghadd.core.data

import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/** Per-file release assets and selective downloads (decision 0034). */
class SelectiveRefreshTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private val release = FakeRelease()
    private var settings: FilterSettings? = null

    private val nsfw = TestList("nsfw", listOf("adult.test", "bad.example"))
    private val gambling = TestList("gambling-full", listOf("bet.test"), defaultOn = emptyList())
    private val allow = TestList("marriage-allow", listOf("ok.adult.test"), kind = "allow")
    private val hints =
        TestList(
            "ad-sdk-hints",
            listOf("ads.test"),
            kind = "observe",
            category = "ads",
            allowedIn = listOf("play"),
            defaultOn = listOf("play"),
        )

    /** Serves `<build>-<file>` assets and `<build>.zip`. Unknown names get 404. */
    private class FakeRelease : Dispatcher() {
        val assets = HashMap<String, ByteArray>()
        val requested = CopyOnWriteArrayList<String>()

        override fun dispatch(request: RecordedRequest): MockResponse {
            val name = request.url.pathSegments.last()
            requested += name
            val body = assets[name] ?: return MockResponse.Builder().code(404).build()
            return MockResponse.Builder().body(Buffer().write(body)).build()
        }
    }

    @Before
    fun setUp() {
        server.dispatcher = release
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun store(distribution: Distribution = Distribution.PLAY) =
        BlocklistStore(
            root = tmp.root.resolve("lists"),
            client = OkHttpClient(),
            distribution = distribution,
            baseUrl = server.url("/lists-latest/"),
            settings = { settings },
        )

    private fun publish(
        lists: List<TestList>,
        build: String = "play",
        extras: List<TestExtra>? = standardExtras(),
        generatedAt: String = "2026-12-15T00:00:00Z",
    ) {
        release.assets.clear()
        release.assets["$build-manifest.json"] = manifestJson(lists, generatedAt, extras = extras).toByteArray()
        lists.forEach { release.assets["$build-${it.file}"] = it.bytes }
        extras.orEmpty().forEach { release.assets["$build-${it.file}"] = it.bytes }
        release.assets["$build.zip"] = buildZip(lists, generatedAt)
        release.requested.clear()
    }

    private fun on(vararg ids: String) = FilterSettings(GenderTarget.BOTH, listOverrides = ids.associateWith { true })

    @Test
    fun downloadsOnlyEnabledBlockListsPlusAllowObserveAndExtras() =
        runTest {
            publish(listOf(nsfw, gambling, allow, hints))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            assertEquals(
                setOf(
                    "play-manifest.json",
                    "play-nsfw.ghbl",
                    "play-marriage-allow.ghbl",
                    "play-ad-sdk-hints.ghbl",
                    "play-safesearch.json",
                    "play-ad_rules.json",
                ),
                release.requested.toSet(),
            )
            val loaded = store.load(null)
            assertEquals(emptySet<String>(), loaded.missingLists)
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("adult.test"))
            assertEquals(MatchResult.Allowed("marriage-allow"), loaded.matcher.match("ok.adult.test"))
            assertTrue(loaded.safeSearchFile!!.readText().contains("rules"))
        }

    @Test
    fun aNewlyEnabledListIsMissingUntilTheNextRefreshFetchesOnlyIt() =
        runTest {
            publish(listOf(nsfw, gambling, allow))
            val store = store()
            assertTrue(store.refresh().isSuccess)

            val before = store.load(on("gambling-full"))
            assertEquals(setOf("gambling-full"), before.missingLists)
            // The lists that are there keep working.
            assertEquals(MatchResult.Blocked("nsfw", "adult"), before.matcher.match("adult.test"))

            settings = on("gambling-full")
            release.requested.clear()
            assertTrue(store.refresh().isSuccess)
            assertEquals(
                setOf("play-manifest.json", "play-gambling-full.ghbl"),
                release.requested.toSet(),
            )
            val after = store.load(on("gambling-full"))
            assertEquals(emptySet<String>(), after.missingLists)
            assertEquals(MatchResult.Blocked("gambling-full", "adult"), after.matcher.match("bet.test"))
            assertEquals(MatchResult.Blocked("nsfw", "adult"), after.matcher.match("adult.test"))
        }

    @Test
    fun aChangedListIsDownloadedAgainAndADisabledOneIsDropped() =
        runTest {
            publish(listOf(nsfw, allow))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            val newer = TestList("nsfw", listOf("adult.test", "bad.example", "new.test"))
            publish(listOf(newer, allow), generatedAt = "2026-12-22T00:00:00Z")
            settings = FilterSettings(GenderTarget.BOTH, listOverrides = mapOf("nsfw" to true))
            assertTrue(store.refresh().isSuccess)
            assertTrue("play-nsfw.ghbl" in release.requested)
            assertFalse("play-marriage-allow.ghbl" in release.requested)
            assertEquals(MatchResult.Blocked("nsfw", "adult"), store.load(null).matcher.match("new.test"))

            settings = FilterSettings(GenderTarget.BOTH, listOverrides = mapOf("nsfw" to false))
            assertTrue(store.refresh().isSuccess)
            val files = setDir().list()!!.toSet()
            assertFalse("nsfw.ghbl" in files)
            assertTrue("marriage-allow.ghbl" in files)
        }

    @Test
    fun aBadHashFailsAndKeepsThePreviousSet() =
        runTest {
            publish(listOf(nsfw, allow))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            publish(listOf(nsfw, allow), generatedAt = "2026-12-22T00:00:00Z")
            release.assets["play-nsfw.ghbl"] = TestList("nsfw", listOf("other.test")).bytes
            // Force a download: the installed copy no longer matches the new manifest's hash.
            setDir().resolve("nsfw.ghbl").writeBytes(TestList("nsfw", listOf("stale.test")).bytes)
            assertTrue(store.refresh().isFailure)
            assertEquals("2026-12-15T00:00:00Z", store.load(null).manifest!!.generatedAt)
        }

    @Test
    fun aListThisBuildMayNotHaveFailsTheUpdate() =
        runTest {
            val ads = TestList("ads", listOf("ads.test"), category = "ads", allowedIn = listOf("apk"), defaultOn = listOf("apk"))
            publish(listOf(nsfw, ads))
            assertTrue(store().refresh().isFailure)
            assertFalse("play-ads.ghbl" in release.requested)
        }

    @Test
    fun aReleaseWithoutPerFileAssetsFallsBackToTheZip() =
        runTest {
            publish(listOf(nsfw, allow))
            release.assets.remove("play-manifest.json")
            assertTrue(store().refresh().isSuccess)
            assertEquals(listOf("play-manifest.json", "play.zip"), release.requested.toList())
        }

    @Test
    fun aManifestWithoutTheSafeSearchExtraFallsBackToTheZip() =
        runTest {
            publish(listOf(nsfw, allow), extras = null)
            assertTrue(store().refresh().isSuccess)
            assertTrue("play.zip" in release.requested)
        }

    @Test
    fun aServerErrorOnTheManifestIsAFailureWithoutTheZip() =
        runTest {
            server.close()
            assertTrue(store().refresh().isFailure)
        }

    @Test
    fun adRulesAreFoundAfterAnInstallAndNotBefore() =
        runTest {
            val store = store()
            assertNull(store.adRulesFile())
            assertNull(store.downloadedAdRules())
            publish(listOf(nsfw), extras = standardExtras(adRules = """{"version":9,"minAppVersion":1}"""))
            assertTrue(store.refresh().isSuccess)
            assertEquals("ad_rules.json", store.adRulesFile()!!.name)
            assertEquals("""{"version":9,"minAppVersion":1}""", store.downloadedAdRules())
        }

    @Test
    fun anOldZipHasNoAdRules() =
        runTest {
            publish(listOf(nsfw))
            release.assets.remove("play-manifest.json")
            val store = store()
            assertTrue(store.refresh().isSuccess)
            assertNull(store.downloadedAdRules())
        }

    @Test
    fun aZipKeepsAndChecksItsExtras() =
        runTest {
            val extras = standardExtras()
            val manifest = manifestJson(listOf(nsfw), extras = extras).toByteArray()
            val entries = mapOf("manifest.json" to manifest, nsfw.file to nsfw.bytes) + extras.associate { it.file to it.bytes }
            release.assets["play.zip"] = zipOf(entries)
            val store = store()
            assertTrue(store.refresh().isSuccess)
            assertEquals("""{"version":7,"minAppVersion":1}""", store.downloadedAdRules())

            val tampered = entries + ("ad_rules.json" to "{}".toByteArray())
            release.assets["play.zip"] = zipOf(tampered)
            assertTrue(store.refresh().isFailure)
        }

    private fun setDir() =
        tmp.root
            .resolve("lists")
            .listFiles()!!
            .single { it.name.startsWith("set-") }
}

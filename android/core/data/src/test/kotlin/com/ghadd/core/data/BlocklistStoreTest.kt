package com.ghadd.core.data

import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.hours

class BlocklistStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val server = MockWebServer()
    private var now = 1_000_000_000L

    private val nsfw = TestList("nsfw", listOf("adult.test", "bad.example"))
    private val gambling = TestList("gambling-full", listOf("bet.test"), defaultOn = emptyList())
    private val allow = TestList("marriage-allow", listOf("ok.adult.test"), kind = "allow")

    @Before
    fun setUp() {
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    private val listErrors = mutableListOf<String>()

    private fun store(distribution: Distribution = Distribution.PLAY) =
        BlocklistStore(
            root = tmp.root.resolve("lists"),
            client = OkHttpClient(),
            distribution = distribution,
            baseUrl = server.url("/lists-latest/"),
            clock = { now },
            onListError = { id, _ -> listErrors += id },
        )

    /** A release with only `<build>.zip`, as before decision 0034: the manifest asset is missing. */
    private fun serve(
        zip: ByteArray,
        code: Int = 200,
    ) {
        server.enqueue(MockResponse.Builder().code(404).build())
        server.enqueue(
            MockResponse
                .Builder()
                .code(code)
                .body(Buffer().write(zip))
                .build(),
        )
    }

    private fun settings() = FilterSettings(genderTarget = GenderTarget.BOTH)

    @Test
    fun firstRunIsEmptyAndFlagged() =
        runTest {
            val loaded = store().load(null)
            assertTrue(loaded.isFirstRun)
            assertNull(loaded.safeSearchFile)
            assertEquals(MatchResult.NotListed, loaded.matcher.match("adult.test"))
        }

    @Test
    fun happyPathInstallsAndLoads() =
        runTest {
            serve(buildZip(listOf(nsfw, gambling, allow)))
            val store = store()
            val outcome = store.refresh().getOrThrow()
            assertEquals(3, outcome.listCount)
            assertEquals("/lists-latest/play-manifest.json", server.takeRequest().url.encodedPath)
            assertEquals("/lists-latest/play.zip", server.takeRequest().url.encodedPath)

            val loaded = store.load(settings())
            assertFalse(loaded.isFirstRun)
            assertEquals(setOf("nsfw"), loaded.enabledBlockLists)
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("www.adult.test"))
            assertEquals(MatchResult.Allowed("marriage-allow"), loaded.matcher.match("ok.adult.test"))
            assertEquals(MatchResult.NotListed, loaded.matcher.match("bet.test"))
            assertTrue(loaded.safeSearchFile!!.readText().contains("forcesafesearch"))
        }

    @Test
    fun observeListLoadsInPlayAndNeverBlocks() =
        runTest {
            val hints =
                TestList(
                    "ad-sdk-hints",
                    listOf("applovin.test"),
                    kind = "observe",
                    category = "ads",
                    allowedIn = listOf("play"),
                    defaultOn = listOf("play"),
                )
            serve(buildZip(listOf(nsfw, hints)))
            val store = store(Distribution.PLAY)
            assertTrue(store.refresh().isSuccess)
            val loaded = store.load(settings())
            assertEquals(setOf("nsfw"), loaded.enabledBlockLists)
            assertEquals(setOf("ad-sdk-hints"), loaded.enabledObserveLists)
            assertEquals(MatchResult.Observed("ad-sdk-hints", "ads"), loaded.matcher.match("ms.applovin.test"))
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("adult.test"))
        }

    @Test
    fun overridesChangeWhatLoads() =
        runTest {
            serve(buildZip(listOf(nsfw, gambling, allow)))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            val loaded = store.load(settings().copy(listOverrides = mapOf("gambling-full" to true, "nsfw" to false)))
            assertEquals(setOf("gambling-full"), loaded.enabledBlockLists)
            assertEquals(MatchResult.Blocked("gambling-full", "adult"), loaded.matcher.match("bet.test"))
            assertEquals(MatchResult.NotListed, loaded.matcher.match("adult.test"))
        }

    @Test
    fun badSha256IsRejected() =
        runTest {
            serve(buildZip(listOf(nsfw), shaFor = { "0".repeat(64) }))
            val store = store()
            assertTrue(store.refresh().isFailure)
            assertTrue(store.load(null).isFirstRun)
        }

    @Test
    fun listNotAllowedInPlayIsRejectedAndNeverStored() =
        runTest {
            val ads = TestList("ads", listOf("ads.test"), category = "ads", allowedIn = listOf("apk"), defaultOn = listOf("apk"))
            serve(buildZip(listOf(nsfw, ads)))
            val store = store(Distribution.PLAY)
            assertTrue(store.refresh().isFailure)
            val files =
                tmp.root
                    .resolve("lists")
                    .walkTopDown()
                    .filter { it.isFile }
                    .map { it.name }
                    .toList()
            assertFalse("ads.ghbl" in files)
            assertTrue(store.load(null).isFirstRun)
        }

    @Test
    fun sameZipInstallsInApk() =
        runTest {
            val ads = TestList("ads", listOf("ads.test"), category = "ads", allowedIn = listOf("apk"), defaultOn = listOf("apk"))
            serve(buildZip(listOf(nsfw, ads)))
            val store = store(Distribution.APK)
            assertTrue(store.refresh().isSuccess)
            assertEquals(MatchResult.Blocked("ads", "ads"), store.load(null).matcher.match("ads.test"))
        }

    @Test
    fun truncatedZipIsRejected() =
        runTest {
            val zip = buildZip(listOf(nsfw, gambling))
            serve(zip.copyOf(zip.size / 2))
            val store = store()
            assertTrue(store.refresh().isFailure)
            assertTrue(store.load(null).isFirstRun)
        }

    @Test
    fun httpErrorIsAFailure() =
        runTest {
            serve(ByteArray(0), code = 404)
            assertTrue(store().refresh().isFailure)
        }

    @Test
    fun zipWithPathTraversalIsRejected() =
        runTest {
            serve(buildZip(listOf(nsfw), extra = mapOf("../evil.ghbl" to ByteArray(1))))
            assertTrue(store().refresh().isFailure)
            assertFalse(tmp.root.resolve("evil.ghbl").exists())
        }

    @Test
    fun missingSafeSearchIsRejected() =
        runTest {
            val zip = zipOf(mapOf("manifest.json" to manifestJson(listOf(nsfw)).toByteArray(), nsfw.file to nsfw.bytes))
            serve(zip)
            assertTrue(store().refresh().isFailure)
        }

    @Test
    fun failedUpdateKeepsPreviousSet() =
        runTest {
            val store = store()
            serve(buildZip(listOf(nsfw), generatedAt = "2026-12-01T00:00:00Z"))
            assertTrue(store.refresh().isSuccess)
            serve(buildZip(listOf(gambling), generatedAt = "2026-12-08T00:00:00Z", shaFor = { "f".repeat(64) }))
            assertTrue(store.refresh().isFailure)

            val loaded = store.load(null)
            assertEquals("2026-12-01T00:00:00Z", loaded.manifest!!.generatedAt)
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("adult.test"))
            assertEquals(
                1,
                tmp.root
                    .resolve("lists")
                    .listFiles()!!
                    .count { it.name.startsWith("set-") },
            )
        }

    @Test
    fun successfulUpdateReplacesAndPrunesOldSet() =
        runTest {
            val store = store()
            serve(buildZip(listOf(nsfw), generatedAt = "2026-12-01T00:00:00Z"))
            assertTrue(store.refresh().isSuccess)
            serve(buildZip(listOf(gambling), generatedAt = "2026-12-08T00:00:00Z"))
            assertTrue(store.refresh().isSuccess)

            val loaded = store.load(settings().copy(listOverrides = mapOf("gambling-full" to true)))
            assertEquals("2026-12-08T00:00:00Z", loaded.manifest!!.generatedAt)
            assertEquals(
                1,
                tmp.root
                    .resolve("lists")
                    .listFiles()!!
                    .count { it.name.startsWith("set-") },
            )
        }

    private fun installedSet() =
        tmp.root
            .resolve("lists")
            .listFiles()!!
            .first { it.name.startsWith("set-") }

    @Test
    fun corruptInstalledManifestFallsBackToEmpty() =
        runTest {
            serve(buildZip(listOf(nsfw)))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            installedSet().resolve("manifest.json").writeText("{")
            assertTrue(store.load(null).isFirstRun)
        }

    @Test
    fun oneCorruptListIsSkippedAndTheRestLoad() =
        runTest {
            // Review 2026-12-16: one bad file turned every list off, silently.
            val dating = TestList("dating", listOf("date.test"))
            serve(buildZip(listOf(nsfw, dating, allow)))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            installedSet().resolve("nsfw.ghbl").writeBytes(ByteArray(10))

            val loaded = store.load(null)
            assertFalse(loaded.isFirstRun)
            assertEquals(setOf("dating"), loaded.enabledBlockLists)
            assertEquals(MatchResult.Blocked("dating", "adult"), loaded.matcher.match("date.test"))
            assertEquals(MatchResult.Allowed("marriage-allow"), loaded.matcher.match("ok.adult.test"))
            // Reported as missing, so the running filter downloads it again (decision 0034).
            assertEquals(setOf("nsfw"), loaded.missingLists)
            assertEquals(listOf("nsfw"), listErrors)
        }

    @Test
    fun aCorruptAllowListDoesNotStopTheBlockLists() =
        runTest {
            serve(buildZip(listOf(nsfw, allow)))
            val store = store()
            assertTrue(store.refresh().isSuccess)
            installedSet().resolve("marriage-allow.ghbl").writeBytes(ByteArray(10))

            val loaded = store.load(null)
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("ok.adult.test"))
            assertEquals(setOf("marriage-allow"), loaded.missingLists)
        }

    @Test
    fun refreshDueFollowsInterval() =
        runTest {
            val store = store()
            assertTrue(store.isRefreshDue())
            serve(buildZip(listOf(nsfw)))
            assertTrue(store.refresh().isSuccess)
            val installed = tmp.root.resolve("lists/CURRENT").lastModified()
            now = installed + 23.hours.inWholeMilliseconds
            assertFalse(store.isRefreshDue())
            assertNull(store.refreshIfDue())
            now = installed + 25.hours.inWholeMilliseconds
            assertTrue(store.isRefreshDue())
            serve(buildZip(listOf(nsfw)))
            assertNotNull(store.refreshIfDue())
        }
}

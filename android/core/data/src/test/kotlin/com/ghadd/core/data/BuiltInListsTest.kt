package com.ghadd.core.data

import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Per-app lists that ship in the APK work at once, offline; a newer download replaces them (decision 0044). */
class BuiltInListsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val builtIns =
        BuiltInLists(Instant.parse("2026-12-10T00:00:00Z"), mapOf("app-facebook" to { "# Facebook\nfacebook.com\nfbcdn.net\n" }))
    private val nsfw = TestList("nsfw", listOf("adult.test"))

    /** The downloaded copy knows one more name than the built-in one. */
    private val facebook =
        TestList("app-facebook", listOf("facebook.com", "fbcdn.net", "new.fb.test"), category = "apps", defaultOn = emptyList())

    private fun store() =
        BlocklistStore(
            root = tmp.root.resolve("lists"),
            client = OkHttpClient(),
            distribution = Distribution.APK,
            baseUrl = "http://127.0.0.1:9/".toHttpUrl(),
            builtIns = builtIns,
        )

    private fun facebookOn() = FilterSettings(GenderTarget.BOTH, blockedApps = setOf("app-facebook"))

    /** Installs a set by hand, as a refresh would leave it. */
    private fun install(
        generatedAt: String,
        lists: List<TestList>,
        files: List<TestList> = lists,
    ) {
        val root = tmp.root.resolve("lists").apply { mkdirs() }
        val set = File(root, "set-test").apply { mkdirs() }
        File(set, "manifest.json").writeText(manifestJson(lists, generatedAt, extras = standardExtras()))
        File(set, "safesearch.json").writeBytes(SAFE_SEARCH_BYTES)
        files.forEach { File(set, it.file).writeBytes(it.bytes) }
        File(root, "CURRENT").writeText(set.name)
    }

    @Test
    fun beforeAnyDownloadATurnedOnAppIsBlockedAtOnce() =
        runTest {
            val loaded = store().load(facebookOn())
            assertTrue(loaded.isFirstRun)
            assertEquals(MatchResult.Blocked("app-facebook", "apps"), loaded.matcher.match("graph.facebook.com"))
            assertEquals(setOf("app-facebook"), loaded.enabledBlockLists)
            assertEquals(emptySet<String>(), loaded.missingLists)
        }

    @Test
    fun anAppTheUserDidNotTurnOnIsNotBlocked() =
        runTest {
            assertEquals(MatchResult.NotListed, store().load(FilterSettings(GenderTarget.BOTH)).matcher.match("facebook.com"))
            assertEquals(MatchResult.NotListed, store().load(null).matcher.match("facebook.com"))
        }

    @Test
    fun aSetWithoutTheAppFileUsesTheBuiltInCopyAndReportsNothingMissing() =
        runTest {
            // Decision 0034 downloads a list only after it is turned on.
            install("2026-12-15T00:00:00Z", listOf(nsfw, facebook), files = listOf(nsfw))
            val loaded = store().load(facebookOn())
            assertEquals(MatchResult.Blocked("app-facebook", "apps"), loaded.matcher.match("facebook.com"))
            assertEquals(MatchResult.Blocked("nsfw", "adult"), loaded.matcher.match("adult.test"))
            assertEquals(emptySet<String>(), loaded.missingLists)
            assertEquals(setOf("nsfw", "app-facebook"), loaded.enabledBlockLists)
        }

    @Test
    fun aDownloadedCopyFromANewerSetWins() =
        runTest {
            install("2026-12-15T00:00:00Z", listOf(nsfw, facebook))
            assertEquals(MatchResult.Blocked("app-facebook", "apps"), store().load(facebookOn()).matcher.match("new.fb.test"))
        }

    @Test
    fun theBuiltInCopyWinsOverADownloadFromAnOlderSet() =
        runTest {
            install("2026-12-01T00:00:00Z", listOf(nsfw, facebook))
            val loaded = store().load(facebookOn())
            assertEquals(MatchResult.NotListed, loaded.matcher.match("new.fb.test"))
            assertEquals(MatchResult.Blocked("app-facebook", "apps"), loaded.matcher.match("facebook.com"))
        }

    @Test
    fun aBuiltInListTheManifestDoesNotKnowStillLoads() =
        runTest {
            install("2026-12-15T00:00:00Z", listOf(nsfw))
            assertEquals(MatchResult.Blocked("app-facebook", "apps"), store().load(facebookOn()).matcher.match("fbcdn.net"))
        }
}

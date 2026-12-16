package com.ghadd.app.data

import android.app.Application
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

/** The APK carries every per-app list of `lists.yaml`, so turning one on works offline (decision 0044). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class BuiltInListAssetsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val builtIns = BuiltInListAssets.load(RuntimeEnvironment.getApplication().assets)

    /** `apps:` entries of `lists.yaml`: id to its single source. */
    private val yamlApps: Map<String, String> by lazy {
        val yaml = File("../../blocklists/lists.yaml").readText().substringAfter("\napps:\n")
        Regex("""- id: (\S+)\s+name: .+\s+sources: \[([^\]]+)]""").findAll(yaml).associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    @Test
    fun everyAppOfListsYamlShipsInTheApk() {
        assertTrue(yamlApps.isNotEmpty())
        assertEquals(yamlApps.keys, builtIns.ids)
        // The build names each asset after its file, so ids must follow the file names.
        for ((id, source) in yamlApps) assertEquals("blocklists/curated/apps/${id.removePrefix("app-")}.txt", source)
    }

    @Test
    fun theBuiltInListsCarryTheirLastChangeDate() {
        assertTrue(builtIns.generatedAt.isAfter(Instant.parse("2026-01-01T00:00:00Z")))
    }

    @Test
    fun facebookIsBlockedBeforeAnyDownload() =
        runTest {
            val store = BlocklistStore(tmp.root, OkHttpClient(), Distribution.APK, builtIns = builtIns)
            val matcher: DomainMatcher = store.load(FilterSettings(GenderTarget.WOMEN, blockedApps = setOf("app-facebook"))).matcher
            for (name in listOf("facebook.com", "graph.facebook.com", "edge-mqtt.facebook.com", "scontent.xx.fbcdn.net")) {
                assertEquals(name, MatchResult.Blocked("app-facebook", "apps"), matcher.match(name))
            }
        }
}

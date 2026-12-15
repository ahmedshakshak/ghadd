package com.ghadd.core.data

import com.ghadd.core.blocklist.AllowList
import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblFormatException
import com.ghadd.core.blocklist.HashedDomainSet
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ObserveList
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** The lists a [DomainMatcher] was built from. [manifest] is null on first run, before any download. */
class LoadedLists(
    val matcher: DomainMatcher,
    val manifest: Manifest?,
    /** `safesearch.json` of the installed set, or null on first run. `core:dns` parses it. */
    val safeSearchFile: File?,
    /** Ids of the block lists in [matcher]. */
    val enabledBlockLists: Set<String>,
    /** Ids of the observe lists in [matcher] (decision 0027). */
    val enabledObserveLists: Set<String> = emptySet(),
) {
    /** True before the first successful download. Safe search and an empty matcher still work. */
    val isFirstRun: Boolean get() = manifest == null
}

/** Result of a successful [BlocklistStore.refresh]. */
data class RefreshOutcome(
    val generatedAt: String,
    val listCount: Int,
)

/**
 * Keeps the downloaded lists under [root] and builds the [DomainMatcher] (decisions 0010, 0023).
 * No list ships in the APK. A failed download keeps the previous set.
 */
class BlocklistStore(
    root: File,
    private val client: OkHttpClient,
    private val distribution: Distribution,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val sets = ListSetDirectory(root)
    private val installer = ListInstaller(client, distribution)
    private val refreshLock = Mutex()

    /** Memory-maps the enabled lists of the installed set. An empty matcher on first run or if the set is unreadable. */
    suspend fun load(settings: FilterSettings?): LoadedLists =
        withContext(dispatcher) {
            val dir = sets.current() ?: return@withContext empty()
            try {
                loadFrom(dir, settings)
            } catch (e: GhblFormatException) {
                empty()
            } catch (e: IOException) {
                empty()
            }
        }

    /** Downloads the newest set and activates it. On any failure the previous set stays active. */
    suspend fun refresh(): Result<RefreshOutcome> =
        refreshLock.withLock {
            withContext(dispatcher) {
                val staging = sets.newStaging()
                try {
                    val manifest = installer.install(baseUrl.newBuilder().addPathSegment("${distribution.id}.zip").build(), staging)
                    sets.activate(staging)
                    Result.success(RefreshOutcome(manifest.generatedAt, manifest.lists.size))
                } catch (e: Exception) {
                    sets.discard(staging)
                    Result.failure(e)
                }
            }
        }

    /** True when no set is installed or the last update is older than [minInterval]. */
    fun isRefreshDue(minInterval: Duration = DEFAULT_MIN_INTERVAL): Boolean {
        val installed = sets.installedAt() ?: return true
        return clock() - installed >= minInterval.inWholeMilliseconds
    }

    /** Runs [refresh] only if [isRefreshDue]. Returns null when the installed set is recent enough. */
    suspend fun refreshIfDue(minInterval: Duration = DEFAULT_MIN_INTERVAL): Result<RefreshOutcome>? =
        if (isRefreshDue(minInterval)) refresh() else null

    private fun empty() = LoadedLists(DomainMatcher(emptyList()), null, null, emptySet())

    private fun loadFrom(
        dir: File,
        settings: FilterSettings?,
    ): LoadedLists {
        val manifest = Manifest.parse(File(dir, ListInstaller.MANIFEST).readText())
        val enabled = ListResolver.enabled(manifest, distribution, settings)
        val blocks = ArrayList<BlockList>()
        val allows = ArrayList<AllowList>()
        val observes = ArrayList<ObserveList>()
        for (list in enabled) {
            val set = FileChannel.open(File(dir, list.file).toPath()).use { HashedDomainSet.read(it.mapReadOnly()) }
            when (list.kind) {
                ListKind.BLOCK -> blocks += BlockList(list.id, list.category, set)
                ListKind.ALLOW -> allows += AllowList(list.id, set)
                ListKind.OBSERVE -> observes += ObserveList(list.id, list.category, set)
            }
        }
        return LoadedLists(
            matcher = DomainMatcher(blocks, allows, observes),
            manifest = manifest,
            safeSearchFile = File(dir, ListInstaller.SAFE_SEARCH),
            enabledBlockLists = blocks.map { it.id }.toSet(),
            enabledObserveLists = observes.map { it.id }.toSet(),
        )
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://github.com/ahmedshakshak/ghadd/releases/download/lists-latest/"
        val DEFAULT_MIN_INTERVAL: Duration = 24.hours
    }
}

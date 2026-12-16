package com.ghadd.core.data

import android.util.Log
import com.ghadd.core.blocklist.AllowList
import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblFormatException
import com.ghadd.core.blocklist.HashedDomainSet
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ManifestExtra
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
    /**
     * Ids of enabled lists whose file is not in the installed set yet, because a refresh downloads
     * only the lists in use (decision 0034), or cannot be read (decision 0041). A
     * [BlocklistStore.refresh] fetches them.
     */
    val missingLists: Set<String> = emptySet(),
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
 * Keeps the downloaded lists under [root] and builds the [DomainMatcher] (decisions 0010, 0023, 0034).
 * No list ships in the APK. A failed download keeps the previous set.
 *
 * A refresh downloads the manifest, then only the lists [settings] enable plus every allow and
 * observe list. Files that did not change are copied from the active set. Releases without
 * per-file assets fall back to the whole `<build>.zip`.
 */
class BlocklistStore(
    root: File,
    private val client: OkHttpClient,
    private val distribution: Distribution,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    /** The user's current settings, read at each refresh. Null means defaults (before onboarding). */
    private val settings: suspend () -> FilterSettings? = { null },
    /** Told about an installed list file that cannot be read. The list is skipped; the others load. */
    private val onListError: (listId: String, error: Exception) -> Unit = { id, e -> Log.w(TAG, "list $id is unreadable; skipped", e) },
    /** Per-app lists that ship in the APK (decision 0044). They work before any download. */
    private val builtIns: BuiltInLists = BuiltInLists.NONE,
) {
    private val sets = ListSetDirectory(root)
    private val installer = ListInstaller(client, distribution)
    private val selective = SelectiveInstaller(client, distribution)
    private val refreshLock = Mutex()

    /**
     * Memory-maps the enabled lists of the installed set. An empty matcher on first run or if the
     * manifest is unreadable. A list file that cannot be read is skipped and reported in
     * [LoadedLists.missingLists], so a refresh fetches it again.
     */
    suspend fun load(settings: FilterSettings?): LoadedLists =
        withContext(dispatcher) {
            sets.withCurrent { dir ->
                if (dir == null) return@withCurrent empty(settings)
                try {
                    loadFrom(dir, settings)
                } catch (e: GhblFormatException) {
                    empty(settings)
                } catch (e: IOException) {
                    empty(settings)
                }
            }
        }

    /**
     * Downloads the newest set and activates it. On any failure the previous set stays active.
     * Also call it when [LoadedLists.missingLists] is not empty, to fetch newly enabled lists.
     */
    suspend fun refresh(): Result<RefreshOutcome> =
        refreshLock.withLock {
            val current =
                try {
                    settings()
                } catch (_: IOException) {
                    null
                }
            withContext(dispatcher) {
                val staging = sets.newStaging()
                try {
                    val manifest =
                        selective.install(baseUrl, staging, sets.current(), current)
                            ?: installer.install(baseUrl.newBuilder().addPathSegment("${distribution.id}.zip").build(), staging)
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

    /** Path of the installed `ad_rules.json`, or null when the set has none (decision 0034). */
    fun adRulesFile(): File? =
        try {
            val dir = sets.current() ?: return null
            val extra = Manifest.parse(File(dir, ListInstaller.MANIFEST).readText()).extra(ManifestExtra.AD_RULES) ?: return null
            File(dir, extra.file).takeIf { it.isFile }
        } catch (_: GhblFormatException) {
            null
        } catch (_: IOException) {
            null
        }

    /**
     * Text of the installed `ad_rules.json`, or null when none is installed. Blocking file I/O.
     * The app passes it to the shield as an `AdRulesProvider`; the shield keeps the highest
     * readable `version` of this and its bundled asset (decisions 0034, 0036).
     */
    fun downloadedAdRules(): String? =
        sets.withCurrent {
            try {
                adRulesFile()?.readText()
            } catch (_: IOException) {
                null
            }
        }

    /** No usable set: only the built-in app lists the user turned on. */
    private fun empty(settings: FilterSettings?): LoadedLists {
        val blocks = builtInBlocks(settings) { true }
        return LoadedLists(DomainMatcher(blocks), null, null, blocks.map { it.id }.toSet())
    }

    /** Built-in lists turned on in [settings] that pass [use]. */
    private fun builtInBlocks(
        settings: FilterSettings?,
        use: (String) -> Boolean,
    ): List<BlockList> =
        settings
            ?.blockedApps
            .orEmpty()
            .filter { it in builtIns.ids && use(it) }
            .mapNotNull { id -> builtIns.set(id)?.let { BlockList(id, BuiltInLists.CATEGORY, it) } }

    private fun loadFrom(
        dir: File,
        settings: FilterSettings?,
    ): LoadedLists {
        val manifest = Manifest.parse(File(dir, ListInstaller.MANIFEST).readText())
        val enabled = ListResolver.enabled(manifest, distribution, settings)
        val blocks = ArrayList<BlockList>()
        val allows = ArrayList<AllowList>()
        val observes = ArrayList<ObserveList>()
        val missing = HashSet<String>()
        val downloadWins = builtIns.downloadWins(manifest.generatedAt)
        for (list in enabled) {
            val file = File(dir, list.file)
            if (list.kind == ListKind.BLOCK && list.id in builtIns.ids && (!downloadWins || !file.isFile)) {
                // The APK's copy works at once; a newer download replaces it (decision 0044).
                val builtIn = builtIns.set(list.id)
                if (builtIn != null) {
                    blocks += BlockList(list.id, list.category, builtIn)
                    continue
                }
            }
            if (!file.isFile) {
                missing += list.id
                continue
            }
            // One bad file skips that list only. It used to turn every list off (review 2026-12-16).
            val set =
                try {
                    FileChannel.open(file.toPath()).use { HashedDomainSet.read(it.mapReadOnly()) }
                } catch (e: GhblFormatException) {
                    onListError(list.id, e)
                    missing += list.id
                    continue
                } catch (e: IOException) {
                    onListError(list.id, e)
                    missing += list.id
                    continue
                }
            when (list.kind) {
                ListKind.BLOCK -> blocks += BlockList(list.id, list.category, set)
                ListKind.ALLOW -> allows += AllowList(list.id, set)
                ListKind.OBSERVE -> observes += ObserveList(list.id, list.category, set)
            }
        }
        // Built-in lists this manifest does not name at all, for example one added in a newer app.
        blocks += builtInBlocks(settings) { id -> manifest.lists.none { it.id == id } }
        return LoadedLists(
            matcher = DomainMatcher(blocks, allows, observes),
            manifest = manifest,
            safeSearchFile = File(dir, manifest.extra(ManifestExtra.SAFE_SEARCH)?.file ?: ListInstaller.SAFE_SEARCH),
            enabledBlockLists = blocks.map { it.id }.toSet(),
            enabledObserveLists = observes.map { it.id }.toSet(),
            missingLists = missing,
        )
    }

    companion object {
        private const val TAG = "GhaddLists"
        const val DEFAULT_BASE_URL = "https://github.com/ahmedshakshak/ghadd/releases/download/lists-latest/"
        val DEFAULT_MIN_INTERVAL: Duration = 24.hours
    }
}

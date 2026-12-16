package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.data.LoadedLists
import com.ghadd.core.dns.FilterEngine
import com.ghadd.core.dns.SafeSearchFormatException
import com.ghadd.core.dns.SafeSearchRules
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Everything one query needs to be decided. Immutable; a reload builds a new one. */
internal class FilterSnapshot(
    val engine: FilterEngine,
    val safeSearch: SafeSearchRules,
    val settings: FilterSettings,
    /** Block and observe lists in the matcher. */
    val listsLoaded: Int,
    /** True before the first list download (decision 0023). */
    val isFirstRun: Boolean,
    /** Enabled lists not downloaded yet (decision 0034). A refresh fetches them. */
    val missingLists: Set<String> = emptySet(),
    /** Ids of the block lists in [engine]. */
    val blockLists: Set<String> = emptySet(),
) {
    /**
     * True when the block lists differ from [previous], for example an app block turned on. Android
     * caches answers per network, so the service then sets up a new tunnel (decision 0044). False
     * for the first load after a start: that tunnel is new.
     */
    fun blocksChangedFrom(previous: FilterSnapshot?): Boolean = previous != null && previous.blockLists != blockLists

    companion object {
        /** Settings before onboarding. Only the YouTube level matters here, and it keeps its default. */
        val DEFAULT_SETTINGS = FilterSettings(genderTarget = GenderTarget.BOTH)

        /** Built-in protections and [safeSearch] only. Used until the lists are loaded. */
        fun empty(safeSearch: SafeSearchRules) =
            FilterSnapshot(FilterEngine(DomainMatcher(emptyList()), safeSearch), safeSearch, DEFAULT_SETTINGS, 0, true)
    }
}

/** The snapshot the tunnel reads for each query, and the pause switch. */
internal class FilterHolder(
    initial: FilterSnapshot,
) {
    @Volatile var snapshot: FilterSnapshot = initial

    /** While true, every query is forwarded unfiltered and no event is emitted. */
    @Volatile var paused: Boolean = false

    /** Wall-clock end of the pause. A query after it asks the service to resume (decision 0041). */
    @Volatile var pausedUntil: Long = Long.MAX_VALUE
}

/** Builds snapshots from the installed lists. [loadLists] is `BlocklistStore.load` in the app. */
internal class FilterLoader(
    private val loadLists: suspend (FilterSettings?) -> LoadedLists,
    private val bundledSafeSearch: SafeSearchRules,
) {
    /**
     * Loads the lists for [settings]. Safe search comes from the installed set. If that file is
     * broken, the rules of [previous] stay (decision 0022). Before the first download, the rules
     * bundled in the APK apply.
     */
    suspend fun load(
        settings: FilterSettings?,
        previous: FilterSnapshot?,
    ): FilterSnapshot {
        val lists = loadLists(settings)
        val safeSearch = lists.safeSearchFile?.let { readRules(it) } ?: previous?.safeSearch ?: bundledSafeSearch
        return FilterSnapshot(
            engine = FilterEngine(lists.matcher, safeSearch),
            safeSearch = safeSearch,
            settings = settings ?: FilterSnapshot.DEFAULT_SETTINGS,
            listsLoaded = lists.enabledBlockLists.size + lists.enabledObserveLists.size,
            isFirstRun = lists.isFirstRun,
            missingLists = lists.missingLists,
            blockLists = lists.enabledBlockLists,
        )
    }

    private suspend fun readRules(file: File): SafeSearchRules? =
        withContext(Dispatchers.IO) {
            try {
                SafeSearchRules.parse(file.readText())
            } catch (_: SafeSearchFormatException) {
                null
            } catch (_: IOException) {
                null
            }
        }
}

/** Rebuilds the snapshot whenever the settings change or [reloadRequests] ticks (new lists installed). */
internal class FilterReloader(
    private val settings: Flow<FilterSettings?>,
    private val reloadRequests: Flow<Int>,
    private val loader: FilterLoader,
    private val holder: FilterHolder,
    private val onLoaded: (FilterSnapshot) -> Unit = {},
) {
    /** Runs until cancelled. A newer change cancels a load still in progress. */
    suspend fun run() {
        combine(settings, reloadRequests) { current, _ -> current }.collectLatest { current ->
            val snapshot = loader.load(current, holder.snapshot)
            holder.snapshot = snapshot
            onLoaded(snapshot)
        }
    }
}

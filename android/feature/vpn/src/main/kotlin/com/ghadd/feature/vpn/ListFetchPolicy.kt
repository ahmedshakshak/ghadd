package com.ghadd.feature.vpn

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** How the service should download lists after a load. */
internal enum class ListFetch {
    /** First run: download unless a recent set exists (decision 0023). */
    IF_DUE,

    /** Lists the user turned on are not downloaded yet (decision 0034). */
    NOW,
}

/**
 * Decides when the running filter downloads lists. A forced download for the same missing lists
 * is tried once, so a failing download does not loop. A failed one is tried again after
 * [RETRY_DELAYS]; then a new network allows one more try. A load with nothing missing forgets the
 * last try, so lists that go missing again later are downloaded again (decision 0044).
 * Main thread only.
 */
internal class ListFetchPolicy {
    private var tried: Set<String> = emptySet()
    private var failures = 0

    fun afterLoad(snapshot: FilterSnapshot): ListFetch? =
        when {
            snapshot.isFirstRun -> ListFetch.IF_DUE
            snapshot.missingLists.isEmpty() -> {
                // A refresh may drop a list the user turns on again later (phone review 2026-12-16, item 6).
                tried = emptySet()
                failures = 0
                null
            }
            snapshot.missingLists != tried -> {
                tried = snapshot.missingLists
                ListFetch.NOW
            }
            else -> null
        }

    /**
     * A forced download failed. Returns how long to wait before the next [afterLoad] may try again,
     * or null when the retries are used up and only a new network allows one more.
     */
    fun onDownloadFailed(): Duration? {
        val wait = RETRY_DELAYS.getOrNull(failures) ?: return null
        failures++
        tried = emptySet()
        return wait
    }

    fun onNetworkAvailable() {
        tried = emptySet()
        failures = 0
    }

    companion object {
        /** Waits before each retry of a failed forced download. */
        val RETRY_DELAYS: List<Duration> = listOf(1.minutes, 10.minutes)
    }
}

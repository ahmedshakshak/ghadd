package com.ghadd.feature.vpn

/** How the service should download lists after a load. */
internal enum class ListFetch {
    /** First run: download unless a recent set exists (decision 0023). */
    IF_DUE,

    /** Lists the user turned on are not downloaded yet (decision 0034). */
    NOW,
}

/**
 * Decides when the running filter downloads lists. A forced download for the same missing lists
 * is tried once, so a failing download does not loop; a new network allows one more try.
 * Main thread only.
 */
internal class ListFetchPolicy {
    private var tried: Set<String> = emptySet()

    fun afterLoad(snapshot: FilterSnapshot): ListFetch? =
        when {
            snapshot.isFirstRun -> ListFetch.IF_DUE
            snapshot.missingLists.isNotEmpty() && snapshot.missingLists != tried -> {
                tried = snapshot.missingLists
                ListFetch.NOW
            }
            else -> null
        }

    fun onNetworkAvailable() {
        tried = emptySet()
    }
}

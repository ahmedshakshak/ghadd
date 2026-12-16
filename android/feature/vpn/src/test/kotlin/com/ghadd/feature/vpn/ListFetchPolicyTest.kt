package com.ghadd.feature.vpn

import com.ghadd.core.dns.SafeSearchRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListFetchPolicyTest {
    private val empty = FilterSnapshot.empty(SafeSearchRules.EMPTY)

    private fun loaded(missing: Set<String> = emptySet()) =
        FilterSnapshot(empty.engine, empty.safeSearch, empty.settings, listsLoaded = 3, isFirstRun = false, missingLists = missing)

    @Test
    fun firstRunDownloadsIfDue() {
        assertEquals(ListFetch.IF_DUE, ListFetchPolicy().afterLoad(empty))
    }

    @Test
    fun nothingMissingDownloadsNothing() {
        assertNull(ListFetchPolicy().afterLoad(loaded()))
    }

    @Test
    fun missingListsDownloadOnceUntilTheyChangeOrTheNetworkDoes() {
        val policy = ListFetchPolicy()
        assertEquals(ListFetch.NOW, policy.afterLoad(loaded(setOf("hagezi-pro"))))
        assertNull(policy.afterLoad(loaded(setOf("hagezi-pro"))))
        assertEquals(ListFetch.NOW, policy.afterLoad(loaded(setOf("hagezi-pro", "app-tiktok"))))
        policy.onNetworkAvailable()
        assertEquals(ListFetch.NOW, policy.afterLoad(loaded(setOf("hagezi-pro", "app-tiktok"))))
    }

    /**
     * Phone review 2026-12-16, item 6: Facebook on, downloaded; Facebook off; "Update now" drops its
     * file; Facebook on again. The same missing set came back and was never downloaded again.
     */
    @Test
    fun aListMissingAgainAfterItWasInstalledDownloadsAgain() {
        val policy = ListFetchPolicy()
        assertEquals(ListFetch.NOW, policy.afterLoad(loaded(setOf("app-facebook"))))
        assertNull(policy.afterLoad(loaded()))
        assertEquals(ListFetch.NOW, policy.afterLoad(loaded(setOf("app-facebook"))))
    }

    @Test
    fun aFailedDownloadIsTriedAgainAFewTimesThenWaitsForANetwork() {
        val policy = ListFetchPolicy()
        val missing = loaded(setOf("app-facebook"))
        assertEquals(ListFetch.NOW, policy.afterLoad(missing))
        for (wait in ListFetchPolicy.RETRY_DELAYS) {
            assertEquals(wait, policy.onDownloadFailed())
            assertEquals(ListFetch.NOW, policy.afterLoad(missing))
        }
        assertNull(policy.onDownloadFailed())
        assertNull(policy.afterLoad(missing))
        policy.onNetworkAvailable()
        assertEquals(ListFetch.NOW, policy.afterLoad(missing))
    }

    @Test
    fun anInstalledSetResetsTheRetries() {
        val policy = ListFetchPolicy()
        policy.afterLoad(loaded(setOf("app-x")))
        policy.onDownloadFailed()
        policy.afterLoad(loaded())
        assertEquals(ListFetchPolicy.RETRY_DELAYS.first(), policy.onDownloadFailed())
    }
}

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
}

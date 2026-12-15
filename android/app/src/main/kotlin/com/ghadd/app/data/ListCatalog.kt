package com.ghadd.app.data

import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.data.BlocklistStore
import com.ghadd.core.data.RefreshOutcome

/** The installed block lists, as far as the UI cares. */
interface ListCatalog {
    /** Manifest of the installed set, or null before the first download. */
    suspend fun manifest(): Manifest?

    /** Downloads the newest set. */
    suspend fun refresh(): Result<RefreshOutcome>
}

class StoreListCatalog(
    private val store: BlocklistStore,
    /** Called after a download installed a new set, so a running VPN reloads its lists. */
    private val onInstalled: () -> Unit = {},
) : ListCatalog {
    override suspend fun manifest(): Manifest? = store.load(null).manifest

    override suspend fun refresh(): Result<RefreshOutcome> = store.refresh().onSuccess { onInstalled() }
}

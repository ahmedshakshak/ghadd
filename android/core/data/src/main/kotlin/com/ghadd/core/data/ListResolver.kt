package com.ghadd.core.data

import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ManifestList
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings

/** Decides which lists of a manifest are loaded for a build and the user's settings. */
internal object ListResolver {
    /**
     * Allow lists always load. A block or observe list loads when its app id is in `blockedApps`, or else
     * when `listOverrides` says so, or else when it is on by default. Lists not allowed in [distribution] never load.
     */
    fun enabled(
        manifest: Manifest,
        distribution: Distribution,
        settings: FilterSettings?,
    ): List<ManifestList> =
        manifest.listsFor(distribution).filter { list ->
            when {
                list.kind == ListKind.ALLOW -> true
                settings == null -> list.isDefaultOn(distribution)
                list.id in settings.blockedApps -> true
                else -> settings.listOverrides[list.id] ?: list.isDefaultOn(distribution)
            }
        }
}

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
                isForbiddenAdBlock(list, distribution) -> false
                list.kind == ListKind.ALLOW -> true
                settings == null -> list.isDefaultOn(distribution)
                list.id in settings.blockedApps -> true
                else -> settings.listOverrides[list.id] ?: list.isDefaultOn(distribution)
            }
        }

    /**
     * Lists a refresh downloads (decision 0034): every allow and observe list, which are small and
     * always or usually on, plus the block lists [enabled] picks. Others are fetched when turned on.
     */
    fun needed(
        manifest: Manifest,
        distribution: Distribution,
        settings: FilterSettings?,
    ): List<ManifestList> {
        val enabled = enabled(manifest, distribution, settings).mapTo(HashSet()) { it.id }
        return manifest.listsFor(distribution).filter { it.kind != ListKind.BLOCK || it.id in enabled }
    }

    /**
     * Decision 0007: `play` never blocks ads. It may only observe them (0027). The compiler keeps
     * such lists out of `play`; the app enforces it too, whatever a manifest says (review 2026-12-16).
     */
    private fun isForbiddenAdBlock(
        list: ManifestList,
        distribution: Distribution,
    ): Boolean = distribution == Distribution.PLAY && list.kind == ListKind.BLOCK && list.category == ADS

    private const val ADS = "ads"
}

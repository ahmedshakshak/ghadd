package com.ghadd.core.data

import com.ghadd.core.blocklist.HashedDomainSet
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap

/**
 * Block lists that ship in the APK: the curated per-app lists (decision 0044). Turning an app
 * block on then works at once, offline, with no download. A downloaded copy replaces a built-in
 * list when its set was generated at or after [generatedAt].
 */
class BuiltInLists(
    /** When the lists' sources last changed. */
    val generatedAt: Instant,
    /** List id to its text in the `domains` format. Each is read once, on first use. */
    private val texts: Map<String, () -> String>,
) {
    private val sets = ConcurrentHashMap<String, HashedDomainSet>()

    val ids: Set<String> get() = texts.keys

    /** The set of list [id], or null when there is none or it cannot be read. */
    internal fun set(id: String): HashedDomainSet? {
        sets[id]?.let { return it }
        val text = texts[id] ?: return null
        val set =
            try {
                HashedDomainSet.fromDomainsText(text())
            } catch (_: Exception) {
                return null
            }
        return sets.putIfAbsent(id, set) ?: set
    }

    /** True when a downloaded set generated at [setGeneratedAt] is at least as new as these lists. */
    internal fun downloadWins(setGeneratedAt: String): Boolean =
        try {
            !Instant.parse(setGeneratedAt).isBefore(generatedAt)
        } catch (_: DateTimeParseException) {
            false
        }

    companion object {
        /** Category of every built-in list, as in `lists.yaml`. */
        const val CATEGORY = "apps"

        val NONE = BuiltInLists(Instant.EPOCH, emptyMap())
    }
}

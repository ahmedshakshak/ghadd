package com.ghadd.core.blocklist

/**
 * Matches DNS query names against allow and block lists. Immutable and thread safe.
 * Allow lists win over block lists. Within one kind, the most specific suffix wins, then list order.
 */
class DomainMatcher(
    private val blockLists: List<BlockList>,
    private val allowLists: List<AllowList> = emptyList(),
) {
    /** Matches [queryName] (any case, optional trailing dot). Called once per DNS query. */
    fun match(queryName: String): MatchResult {
        val name = DomainHash.normalize(queryName) ?: return MatchResult.NotListed
        var start = 0
        while (start >= 0) {
            val hash = DomainHash.fnv1a64Ascii(name, start)
            for (list in allowLists) if (list.set.contains(hash)) return MatchResult.Allowed(list.id)
            start = nextSuffix(name, start)
        }
        start = 0
        while (start >= 0) {
            val hash = DomainHash.fnv1a64Ascii(name, start)
            for (list in blockLists) {
                if (list.set.contains(hash)) return MatchResult.Blocked(list.id, list.category)
            }
            start = nextSuffix(name, start)
        }
        return MatchResult.NotListed
    }

    private fun nextSuffix(
        name: String,
        start: Int,
    ): Int {
        val dot = name.indexOf('.', start)
        return if (dot < 0) -1 else dot + 1
    }
}

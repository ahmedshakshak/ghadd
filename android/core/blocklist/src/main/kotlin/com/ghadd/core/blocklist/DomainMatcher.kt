package com.ghadd.core.blocklist

/**
 * Matches DNS query names against allow, block and observe lists. Immutable and thread safe.
 * Allow beats block, and block beats observe. Within one kind, the most specific suffix wins, then list order.
 */
class DomainMatcher(
    private val blockLists: List<BlockList>,
    private val allowLists: List<AllowList> = emptyList(),
    private val observeLists: List<ObserveList> = emptyList(),
) {
    /**
     * Matches [queryName] as it came in a DNS query. Called once per query.
     *
     * The name is only lowercased (ASCII) and loses one trailing dot. It is never rejected:
     * a label with a space, a `:` or raw UTF-8 cannot equal a list entry, but its valid parent can.
     */
    fun match(queryName: String): MatchResult {
        val hashes = suffixHashes(queryName) ?: return MatchResult.NotListed
        for (hash in hashes) {
            for (list in allowLists) if (list.set.contains(hash)) return MatchResult.Allowed(list.id)
        }
        for (hash in hashes) {
            for (list in blockLists) {
                if (list.set.contains(hash)) return MatchResult.Blocked(list.id, list.category)
            }
        }
        for (hash in hashes) {
            for (list in observeLists) {
                if (list.set.contains(hash)) return MatchResult.Observed(list.id, list.category)
            }
        }
        return MatchResult.NotListed
    }

    /** Hashes of the name and each parent, most specific first. Null for an empty name. */
    private fun suffixHashes(queryName: String): LongArray? {
        val name = DomainHash.normalizeQuery(queryName)
        if (name.isEmpty()) return null
        var count = 1
        for (c in name) if (c == '.') count++
        val hashes = LongArray(count)
        var start = 0
        for (i in 0 until count) {
            hashes[i] = DomainHash.fnv1a64Ascii(name, start)
            start = name.indexOf('.', start) + 1
        }
        return hashes
    }
}

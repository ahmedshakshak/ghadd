package com.ghadd.core.blocklist

/** Outcome of a lookup: [Allowed], [Blocked] or [NotListed]. */
sealed interface MatchResult {
    /** Some suffix of the name is on allow list [listId]. */
    data class Allowed(
        val listId: String,
    ) : MatchResult

    /** Some suffix of the name is on block list [listId]. */
    data class Blocked(
        val listId: String,
        val category: String,
    ) : MatchResult

    /** No list knows the name, or the name is not a valid domain. */
    data object NotListed : MatchResult
}

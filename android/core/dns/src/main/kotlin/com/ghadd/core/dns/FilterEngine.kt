package com.ghadd.core.dns

import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.model.FilterSettings

/**
 * Decides what to do with a DNS question. Immutable and thread safe; build a new one when lists change.
 *
 * Order: built-in protections, then safe search (exact hosts), then lists (allow beats block).
 */
class FilterEngine(
    private val matcher: DomainMatcher,
    private val safeSearch: SafeSearchRules,
) {
    fun decide(
        question: DnsQuestion,
        settings: FilterSettings,
    ): Decision {
        val name = normalizeName(question.name)
        when (name) {
            BuiltInBlocks.DOH_CANARY_NAME -> return Decision.Block(BuiltInBlocks.DOH_CANARY, Categories.BYPASS)
            BuiltInBlocks.DDR_NAME -> return Decision.Block(BuiltInBlocks.DDR, Categories.BYPASS)
        }
        val rule = safeSearch.ruleFor(name)
        if (rule != null) {
            if (question.type == DnsType.HTTPS || question.type == DnsType.SVCB) {
                return Decision.Block(BuiltInBlocks.SAFE_SEARCH_HINTS, Categories.UNSAFE_SEARCH)
            }
            return Decision.Rewrite(rule.targetFor(settings.youTubeRestriction), rule.id)
        }
        return when (val match = match(name)) {
            is MatchResult.Blocked -> Decision.Block(match.listId, match.category)
            is MatchResult.Allowed, MatchResult.NotListed -> Decision.Forward
        }
    }

    /**
     * The matcher rejects names it cannot normalize, such as labels with spaces or raw UTF-8.
     * Such a name must not slip past a block on its parent, so we retry with the clean suffix.
     */
    private fun match(name: String): MatchResult {
        val result = matcher.match(name)
        if (result != MatchResult.NotListed) return result
        val bad = name.indexOfLast { !it.isPlainNameChar() }
        if (bad < 0) return result
        val dot = name.indexOf('.', bad)
        return if (dot < 0 || dot == name.length - 1) result else matcher.match(name.substring(dot + 1))
    }

    private fun Char.isPlainNameChar() = this in 'a'..'z' || this in '0'..'9' || this == '-' || this == '_' || this == '.'
}

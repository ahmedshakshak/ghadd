package com.ghadd.core.dns

import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.MatchResult
import com.ghadd.core.model.FilterSettings

/**
 * Decides what to do with a DNS question. Immutable and thread safe; build a new one when lists change.
 *
 * Order: built-in protections, then safe search (exact hosts), then the user's allowed domains
 * (decision 0033), then lists (allow beats block, block beats observe).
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
        if (UserAllow.matches(settings.allowedDomains, name)) return Decision.Forward(allowedBy = UserAllow.LIST_ID)
        return when (val match = matcher.match(name)) {
            is MatchResult.Blocked -> Decision.Block(match.listId, match.category)
            is MatchResult.Observed -> Decision.Forward(match.listId, match.category)
            is MatchResult.Allowed -> Decision.Forward(allowedBy = match.listId)
            MatchResult.NotListed -> Decision.Forward()
        }
    }

    /**
     * CNAME cloaking: the block for a forwarded answer whose CNAME [targets] reach a blocked name,
     * or null. A target the user allowed, or one an allow list keeps, does not block. The caller
     * skips this when the queried name itself was allowed: that allows its whole chain.
     */
    fun cnameBlock(
        targets: List<String>,
        settings: FilterSettings,
    ): Decision.Block? {
        for (target in targets) {
            val name = normalizeName(target)
            if (UserAllow.matches(settings.allowedDomains, name)) continue
            val match = matcher.match(name)
            if (match is MatchResult.Blocked) return Decision.Block(match.listId, match.category)
        }
        return null
    }
}

package com.ghadd.core.dns

/** What to do with one DNS question. See decision 0022 for the answers each one produces. */
sealed interface Decision {
    /** Answer with a CNAME to [target] plus the target's records ([DnsResponses.rewrite]). */
    data class Rewrite(
        val target: String,
        val ruleId: String,
    ) : Decision

    /** Blocked by list [listId], or by a built-in protection from [BuiltInBlocks]. */
    data class Block(
        val listId: String,
        val category: String,
    ) : Decision {
        val answer: BlockAnswer
            get() = if (category == Categories.BYPASS) BlockAnswer.NXDOMAIN else BlockAnswer.UNSPECIFIED_ADDRESS
    }

    /**
     * Send the query upstream unchanged. [listId] and [category] name the observe list that
     * matched the name (decision 0027), or are null when no list did. [allowedBy] names the allow
     * list that kept the name from any block list, or [UserAllow.LIST_ID] (decisions 0032, 0033).
     */
    data class Forward(
        val listId: String? = null,
        val category: String? = null,
        val allowedBy: String? = null,
    ) : Decision
}

/** How a [Decision.Block] is answered. */
enum class BlockAnswer {
    /** `0.0.0.0` for A, `::` for AAAA, NODATA for other types. */
    UNSPECIFIED_ADDRESS,

    /** NXDOMAIN, so browsers give up on encrypted DNS and fall back to system DNS. */
    NXDOMAIN,
}

/** Category ids from `blocklists/lists.yaml` that change behavior here. */
object Categories {
    const val BYPASS = "bypass"
    const val ADS = "ads"
    const val UNSAFE_SEARCH = "unsafe-search"
}

/** Protections that are always on. Their list ids never clash with `lists.yaml` ids. */
object BuiltInBlocks {
    /** Firefox turns off its own DoH when this name does not resolve. */
    const val DOH_CANARY_NAME = "use-application-dns.net"

    /** Discovery of Designated Resolvers (RFC 9462) would move clients to encrypted DNS. */
    const val DDR_NAME = "_dns.resolver.arpa"

    const val DOH_CANARY = "builtin-doh-canary"
    const val DDR = "builtin-ddr"

    /** HTTPS and SVCB records of a safe-search host can carry IP hints that skip the rewrite. */
    const val SAFE_SEARCH_HINTS = "builtin-safe-search-hints"
}

/** Names the user always allows from the activity log, with their subdomains (decision 0033). */
object UserAllow {
    /** [Decision.Forward.allowedBy] and [DnsEvent.allowedBy] for a name the user allowed. */
    const val LIST_ID = "user-allow"

    /** True when [name] or one of its parent domains is in [domains]. [name] is lowercase, without a trailing dot. */
    fun matches(
        domains: Set<String>,
        name: String,
    ): Boolean {
        if (domains.isEmpty() || name.isEmpty()) return false
        var start = 0
        while (true) {
            if (name.substring(start) in domains) return true
            val dot = name.indexOf('.', start)
            if (dot < 0) return false
            start = dot + 1
        }
    }

    /** Lowercases [domain] and drops a trailing dot, the form stored in settings. Null when empty. */
    fun normalize(domain: String): String? = normalizeName(domain.trim()).takeIf { it.isNotEmpty() }
}

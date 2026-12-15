package com.ghadd.core.dns

/** Kind of a [Decision], for events and statistics. */
enum class DecisionKind { FORWARD, BLOCK, REWRITE }

/**
 * One filter decision. `feature:vpn` emits one per question; `feature:shield` treats
 * [Categories.ADS] events as early warnings (decisions 0007, 0009). In `play` these come from
 * an observe list as FORWARD events; in `apk` from a block list as BLOCK events (decision 0027).
 *
 * [listId] is the block list id for BLOCK, the safe-search rule id for REWRITE, and the observe
 * list id for FORWARD when one matched. [category] is set for BLOCK and for an observed FORWARD.
 * [queryName] is lowercase without a trailing dot.
 */
data class DnsEvent(
    val timestampMillis: Long,
    val queryName: String,
    val queryType: Int,
    val kind: DecisionKind,
    val listId: String?,
    val category: String?,
    /** FORWARD only: the allow list that kept the name from a block list, or [UserAllow.LIST_ID]. */
    val allowedBy: String? = null,
) {
    val isAd: Boolean get() = category == Categories.ADS

    companion object {
        fun of(
            timestampMillis: Long,
            question: DnsQuestion,
            decision: Decision,
        ): DnsEvent {
            val name = normalizeName(question.name)
            return when (decision) {
                is Decision.Block -> DnsEvent(timestampMillis, name, question.type, DecisionKind.BLOCK, decision.listId, decision.category)
                is Decision.Rewrite -> DnsEvent(timestampMillis, name, question.type, DecisionKind.REWRITE, decision.ruleId, null)
                is Decision.Forward ->
                    DnsEvent(
                        timestampMillis,
                        name,
                        question.type,
                        DecisionKind.FORWARD,
                        decision.listId,
                        decision.category,
                        decision.allowedBy,
                    )
            }
        }
    }
}

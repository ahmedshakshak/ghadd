package com.ghadd.core.dns

/** Kind of a [Decision], for events and statistics. */
enum class DecisionKind { FORWARD, BLOCK, REWRITE }

/**
 * One filter decision. `feature:vpn` emits one per question; `feature:shield` treats
 * [Categories.ADS] events as early warnings (decisions 0007, 0009).
 *
 * [listId] is the block list id for BLOCK and the safe-search rule id for REWRITE.
 * [category] is set for BLOCK only. [queryName] is lowercase without a trailing dot.
 */
data class DnsEvent(
    val timestampMillis: Long,
    val queryName: String,
    val queryType: Int,
    val kind: DecisionKind,
    val listId: String?,
    val category: String?,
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
                Decision.Forward -> DnsEvent(timestampMillis, name, question.type, DecisionKind.FORWARD, null, null)
            }
        }
    }
}

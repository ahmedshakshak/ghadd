package com.ghadd.feature.shield.report

/**
 * How often each [SkipReason] happened over the last [windowMillis], for `report.json` (decision
 * 0046, amended 2026-12-18). Counted whether or not the debug log is on. One slot per
 * [bucketMillis], so memory stays fixed. Thread-safe: the shield adds on the main thread, a report
 * reads on an IO thread.
 */
internal class SkipCounts(
    private val windowMillis: Long = WINDOW_MILLIS,
    private val bucketMillis: Long = BUCKET_MILLIS,
) {
    private val reasons = SkipReason.entries
    private val slots = (windowMillis / bucketMillis).toInt()

    /** The bucket each slot counts, or [EMPTY]. */
    private val buckets = LongArray(slots) { EMPTY }
    private val counts = IntArray(slots * reasons.size)
    private val lock = Any()

    fun add(
        reason: SkipReason,
        nowMillis: Long,
    ) {
        val bucket = Math.floorDiv(nowMillis, bucketMillis)
        val slot = Math.floorMod(bucket, slots.toLong()).toInt()
        synchronized(lock) {
            if (buckets[slot] != bucket) {
                buckets[slot] = bucket
                counts.fill(0, slot * reasons.size, (slot + 1) * reasons.size)
            }
            val at = slot * reasons.size + reason.ordinal
            if (counts[at] < Int.MAX_VALUE) counts[at]++
        }
    }

    /** Each reason seen in the last [windowMillis] with its count, highest first. */
    fun counts(nowMillis: Long): Map<String, Int> {
        val now = Math.floorDiv(nowMillis, bucketMillis)
        val totals = LongArray(reasons.size)
        synchronized(lock) {
            for (slot in 0 until slots) {
                val bucket = buckets[slot]
                if (bucket == EMPTY || bucket > now || now - bucket >= slots) continue
                for (reason in reasons.indices) totals[reason] += counts[slot * reasons.size + reason].toLong()
            }
        }
        return reasons.indices
            .filter { totals[it] > 0 }
            .sortedByDescending { totals[it] }
            .associate { reasons[it].label to totals[it].coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
    }

    companion object {
        /** The report window: the buffer keeps about the last minute too. */
        const val WINDOW_MILLIS = DebugReportStore.WINDOW_MILLIS
        const val BUCKET_MILLIS = 1_000L
        private const val EMPTY = Long.MIN_VALUE
    }
}

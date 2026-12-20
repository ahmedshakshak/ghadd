package com.ghadd.feature.shield.report

import com.ghadd.core.policy.PeekFinding
import com.ghadd.core.policy.PeekVerdict
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Decision 0060: one peek at a covered full-screen ad on Android 11 to 13, for logcat and debug
 * reports. Times and counts only, no screen content.
 */
internal class PeekLog(
    /** 1 for the ad's first peek, 2 for the second. */
    val attempt: Int,
    /** From the frame without the cover to the frame with it again. Null: not measured. */
    val uncoveredMillis: Long?,
    /** From the screenshot request to Android's answer. */
    val screenshotMillis: Long,
    /** Ghadd's cover showed in the frame, so the peek failed. */
    val coverInFrame: Boolean,
    /** What Android said: `CAPTURED`, `RATE_LIMITED`, `PROTECTED` or `FAILED`. */
    val result: String,
    /** People tracked in the frame. Null when the frame was not checked. */
    val people: Int?,
    /** The frame was one plain colour: the ad still loading. */
    val blank: Boolean,
    val finding: PeekFinding,
    val verdict: PeekVerdict,
    /** The cover came back when the request went out, not when Android answered. */
    val restoredEarly: Boolean = false,
) {
    /** One `GhaddShield` line: `ad peek 1: uncovered 84 ms, screenshot 61 ms, people 1 (target), keep covered`. */
    fun line(): String =
        "ad peek $attempt: uncovered ${uncoveredMillis?.let {
            "$it ms"
        } ?: "unknown"}, screenshot $screenshotMillis ms, ${what()}, ${verdict.label}"

    private fun what(): String =
        when {
            coverInFrame -> "cover in frame"
            people == null -> if (result == "CAPTURED") "check failed" else "screenshot ${result.lowercase()}"
            else -> "people $people (${finding.label})"
        }

    fun json(): JsonObject =
        buildJsonObject {
            put("attempt", attempt)
            put("uncoveredMs", uncoveredMillis)
            put("screenshotMs", screenshotMillis)
            put("coverInFrame", coverInFrame)
            put("screenshot", result)
            put("people", people)
            put("blank", blank)
            put("finding", finding.label)
            put("verdict", verdict.label)
            put("restored", if (restoredEarly) "at request" else "at answer")
        }
}

/**
 * Decision 0060: the last [MAX] ad peeks, for `report.json`. The shield adds; a report reads on its
 * IO thread. Times are on [android.os.SystemClock.uptimeMillis].
 */
internal class PeekHistory {
    private val peeks = ArrayDeque<Pair<Long, PeekLog>>()

    @Synchronized
    fun add(
        peek: PeekLog,
        atMillis: Long,
    ) {
        if (peeks.size == MAX) peeks.removeFirst()
        peeks.addLast(atMillis to peek)
    }

    /**
     * The `adPeeks` object: how many, the uncovered and screenshot times (min, median, max), and
     * each peek with its age in seconds. Null before any peek.
     */
    @Synchronized
    fun json(nowMillis: Long): JsonObject? {
        if (peeks.isEmpty()) return null
        return buildJsonObject {
            put("count", peeks.size)
            put("failed", peeks.count { it.second.finding == PeekFinding.FAILED })
            spread("uncoveredMs", peeks.mapNotNull { it.second.uncoveredMillis })
            spread("screenshotMs", peeks.map { it.second.screenshotMillis })
            putJsonArray("last") {
                for ((at, peek) in peeks) {
                    add(
                        buildJsonObject {
                            put("secondsAgo", ((nowMillis - at) / 1_000L).coerceAtLeast(0L))
                            for ((key, value) in peek.json()) put(key, value)
                        },
                    )
                }
            }
        }
    }

    private fun JsonObjectBuilder.spread(
        key: String,
        values: List<Long>,
    ) {
        if (values.isEmpty()) return
        val sorted = values.sorted()
        putJsonObject(key) {
            put("min", sorted.first())
            put("median", sorted[sorted.size / 2])
            put("max", sorted.last())
        }
    }

    companion object {
        /** Peeks kept, at most: about ten ads. */
        const val MAX = 20
    }
}

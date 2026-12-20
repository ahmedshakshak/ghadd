package com.ghadd.feature.shield.report

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.PeekFinding
import com.ghadd.core.policy.PeekVerdict
import com.ghadd.feature.shield.ShieldState
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Decision 0060: each ad peek in logcat and in debug reports. */
class PeekLogTest {
    private fun peek(
        uncovered: Long? = 36,
        screenshot: Long = 40,
        cover: Boolean = false,
        result: String = "CAPTURED",
        people: Int? = 1,
        finding: PeekFinding = PeekFinding.TARGET,
        verdict: PeekVerdict = PeekVerdict.KEEP_COVERED,
    ) = PeekLog(1, uncovered, screenshot, cover, result, people, blank = false, finding, verdict, restoredEarly = true)

    @Test
    fun `one line says the times, the people and what follows`() {
        assertEquals("ad peek 1: uncovered 36 ms, screenshot 40 ms, people 1 (target), keep covered", peek().line())
        assertEquals(
            "ad peek 1: uncovered unknown, screenshot 40 ms, cover in frame, peek again",
            peek(uncovered = null, cover = true, people = null, finding = PeekFinding.FAILED, verdict = PeekVerdict.PEEK_AGAIN).line(),
        )
        assertEquals(
            "ad peek 1: uncovered 36 ms, screenshot 40 ms, screenshot rate_limited, peek again",
            peek(result = "RATE_LIMITED", people = null, finding = PeekFinding.FAILED, verdict = PeekVerdict.PEEK_AGAIN).line(),
        )
        assertEquals(
            "ad peek 1: uncovered 36 ms, screenshot 40 ms, people 0 (blank frame), peek again",
            peek(people = 0, finding = PeekFinding.BLANK, verdict = PeekVerdict.PEEK_AGAIN).line(),
        )
    }

    @Test
    fun `the per-capture json holds the numbers`() {
        val json = peek().json()
        assertEquals(36, json["uncoveredMs"]!!.jsonPrimitive.int)
        assertEquals(40, json["screenshotMs"]!!.jsonPrimitive.int)
        assertFalse(json["coverInFrame"]!!.jsonPrimitive.boolean)
        assertEquals("target", json["finding"]!!.jsonPrimitive.content)
        assertEquals("keep covered", json["verdict"]!!.jsonPrimitive.content)
        assertEquals("at request", json["restored"]!!.jsonPrimitive.content)
    }

    @Test
    fun `report json has the ad peeks only after one, with min, median and max`() {
        val report = ShieldReportState()
        val settings = FilterSettings(GenderTarget.WOMEN)
        assertNull(report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)["adPeeks"])
        report.peeks.add(peek(uncovered = 30), 1_000)
        report.peeks.add(peek(uncovered = 50, cover = true, finding = PeekFinding.FAILED), 2_000)
        report.peeks.add(peek(uncovered = 40), 3_000)
        val json =
            report
                .toJson(
                    settings,
                    uptimeMillis = 13_000,
                    wallMillis = 0,
                    state = ShieldState.Disabled,
                    pause = null,
                )["adPeeks"]!!
                .jsonObject
        assertEquals(3, json["count"]!!.jsonPrimitive.int)
        assertEquals(1, json["failed"]!!.jsonPrimitive.int)
        val uncovered = json["uncoveredMs"]!!.jsonObject
        assertEquals(listOf(30, 40, 50), listOf("min", "median", "max").map { uncovered[it]!!.jsonPrimitive.int })
        val last = json["last"]!!.jsonArray
        assertEquals(
            12,
            last
                .first()
                .jsonObject["secondsAgo"]!!
                .jsonPrimitive.int,
        )
    }

    @Test
    fun `the history keeps the last 20 peeks`() {
        val history = PeekHistory()
        repeat(25) { history.add(peek(), it.toLong()) }
        assertEquals(PeekHistory.MAX, history.json(100)!!["count"]!!.jsonPrimitive.int)
    }
}

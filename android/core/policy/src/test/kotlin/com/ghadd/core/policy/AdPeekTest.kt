package com.ghadd.core.policy

import com.ghadd.core.policy.PeekFinding.BLANK
import com.ghadd.core.policy.PeekFinding.FAILED
import com.ghadd.core.policy.PeekFinding.NOBODY
import com.ghadd.core.policy.PeekFinding.NOT_SURE
import com.ghadd.core.policy.PeekFinding.TARGET
import com.ghadd.core.policy.PeekVerdict.KEEP_COVERED
import com.ghadd.core.policy.PeekVerdict.PEEK_AGAIN
import com.ghadd.core.policy.PeekVerdict.UNCOVER
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

/** Decision 0060: Android 11 to 13 cover a full-screen ad, then peek at it. */
class AdPeekTest {
    @ParameterizedTest
    @ValueSource(ints = [30, 31, 32, 33])
    fun `android 11 to 13 peek`(api: Int) {
        assertTrue(AdPeek.appliesTo(api))
    }

    @ParameterizedTest
    @ValueSource(ints = [29, 34, 35, 36, 37])
    fun `older and newer android never peek`(api: Int) {
        assertFalse(AdPeek.appliesTo(api))
    }

    @Test
    fun `the first peek comes when an ad has settled on android 14`() {
        assertEquals(AdCoverController.SETTLE_MILLIS, AdPeekPlan(1_000, keepCovered = false).nextPeekAtMillis!! - 1_000)
    }

    @Test
    fun `keep it covered to the end means no peek at all`() {
        val plan = AdPeekPlan(0, keepCovered = true)
        assertNull(plan.nextPeekAtMillis)
        assertFalse(plan.due(60_000))
    }

    @Test
    fun `a peek is due at its time, not before`() {
        val plan = AdPeekPlan(0, keepCovered = false)
        assertFalse(plan.due(1_999))
        assertTrue(plan.due(2_000))
    }

    /** The decision table of decision 0060, first peek. */
    @Test
    fun `the first peek keeps covered, uncovers or peeks again`() {
        assertEquals(KEEP_COVERED, first(TARGET))
        assertEquals(UNCOVER, first(NOBODY))
        for (finding in listOf(NOT_SURE, BLANK, FAILED)) assertEquals(PEEK_AGAIN, first(finding), finding.name)
    }

    /** The decision table of decision 0060, second peek. */
    @Test
    fun `the second peek decides for good`() {
        assertEquals(KEEP_COVERED, second(TARGET))
        assertEquals(UNCOVER, second(NOBODY))
        // An ad is a risky moment (decision 0053, amended 2026-12-22): not sure keeps it covered.
        assertEquals(KEEP_COVERED, second(NOT_SURE))
        // A blank frame keeps the ad covered, as on Android 14 (item 23). So does a second failed peek.
        assertEquals(KEEP_COVERED, second(BLANK))
        assertEquals(KEEP_COVERED, second(FAILED))
    }

    @Test
    fun `a second peek comes 2 s after the first`() {
        val plan = AdPeekPlan(0, keepCovered = false)
        plan.onPeek(NOT_SURE, nowMillis = 2_100)
        assertEquals(2_100 + AdPeek.AGAIN_AFTER_MILLIS, plan.nextPeekAtMillis)
    }

    @ParameterizedTest
    @EnumSource(PeekFinding::class)
    fun `there are never more than two peeks`(finding: PeekFinding) {
        val plan = AdPeekPlan(0, keepCovered = false)
        var now = 2_000L
        repeat(5) {
            if (plan.due(now)) plan.onPeek(finding, now)
            now += 2_000
        }
        assertTrue(plan.peeks <= AdPeek.MAX_PEEKS)
        assertNull(plan.nextPeekAtMillis)
    }

    @Test
    fun `a peek that was not due changes nothing`() {
        val plan = AdPeekPlan(0, keepCovered = false)
        plan.onPeek(NOBODY, 2_000)
        assertEquals(UNCOVER, plan.onPeek(TARGET, 2_500))
        assertEquals(1, plan.peeks)
    }

    @Test
    fun `someone to hide found before the cover ends the peeks`() {
        val plan = AdPeekPlan(0, keepCovered = false)
        plan.keepCovered()
        assertNull(plan.nextPeekAtMillis)
        assertEquals(KEEP_COVERED, plan.lastVerdict)
    }

    @Test
    fun `what a peek frame shows`() {
        val none = emptyList<HideRule>()
        assertEquals(TARGET, PeekFinding.of(listOf(HideRule.TARGET_VOTE), none, blank = false))
        assertEquals(TARGET, PeekFinding.of(listOf(HideRule.ALL_PEOPLE), none, blank = false))
        assertEquals(TARGET, PeekFinding.of(listOf(HideRule.REST_COVERED), none, blank = false))
        assertEquals(TARGET, PeekFinding.of(listOf(HideRule.NOT_SURE_YET, HideRule.TARGET_VOTE), none, blank = false))
        assertEquals(NOT_SURE, PeekFinding.of(listOf(HideRule.NOT_SURE_YET), none, blank = false))
        // Safety check first off: a person not decided yet is shown while checked.
        assertEquals(NOT_SURE, PeekFinding.of(none, listOf(HideRule.CHECKING), blank = false))
        assertEquals(NOBODY, PeekFinding.of(none, listOf(HideRule.TWO_SURE_VOTES, HideRule.AGREEING_HEADS, HideRule.REST_SHOWN), false))
        assertEquals(NOBODY, PeekFinding.of(none, none, blank = false))
        assertEquals(BLANK, PeekFinding.of(none, none, blank = true))
    }

    private fun first(finding: PeekFinding): PeekVerdict = AdPeekPlan(0, keepCovered = false).onPeek(finding, 2_000)

    private fun second(finding: PeekFinding): PeekVerdict {
        val plan = AdPeekPlan(0, keepCovered = false)
        plan.onPeek(NOT_SURE, 2_000)
        return plan.onPeek(finding, 4_000)
    }
}

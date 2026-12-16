package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.policy.AdCoverController.Companion.MAX_REWARDED_MILLIS
import com.ghadd.core.policy.CoverState.CloseButtonCutout
import com.ghadd.core.policy.CoverState.Covered
import com.ghadd.core.policy.CoverState.EdgesUncovered
import com.ghadd.core.policy.CoverState.Ended
import com.ghadd.core.policy.CoverState.Revealed
import com.ghadd.core.policy.CoverState.RewardedCountdown
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class AdCoverControllerTest {
    private class FakeClock(
        var now: Long = START,
    ) : Clock {
        override fun nowMillis() = now
    }

    private val clock = FakeClock()
    private val button = BoundingBox(980f, 40f, 1060f, 120f)

    private fun cover(
        delay: CloseButtonDelay = CloseButtonDelay.THIRTY,
        rewarded: Boolean = false,
    ) = AdCoverController(clock, delay, rewarded)

    private fun at(offsetMillis: Long) {
        clock.now = START + offsetMillis
    }

    @Test
    fun `a new ad is covered`() {
        val ad = cover()
        assertEquals(Covered, ad.state)
        assertFalse(ad.isFlagged)
    }

    @Test
    fun `a found close button gets a cut-out, and loses it when gone`() {
        val ad = cover()
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
        ad.onCloseButton(null)
        assertEquals(Covered, ad.state)
    }

    @ParameterizedTest
    @EnumSource(CloseButtonDelay::class)
    fun `edges uncover after the user's delay when no button is found`(delay: CloseButtonDelay) {
        val ad = cover(delay)
        at(delay.seconds * 1_000L - 1)
        assertEquals(Covered, ad.state)
        at(delay.seconds * 1_000L)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `a button found after the edges uncovered wins`() {
        val ad = cover(CloseButtonDelay.TEN)
        at(15_000)
        assertEquals(EdgesUncovered, ad.state)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
    }

    @Test
    fun `a safe check reveals from every covered state`() {
        val fromCovered = cover()
        fromCovered.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, fromCovered.state)

        val fromCutout = cover()
        fromCutout.onCloseButton(button)
        fromCutout.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, fromCutout.state)

        val fromEdges = cover(CloseButtonDelay.TEN)
        at(10_000)
        fromEdges.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, fromEdges.state)
    }

    @Test
    fun `a flagged ad stays covered and is never revealed`() {
        val ad = cover(CloseButtonDelay.TEN)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(Covered, ad.state)
        assertTrue(ad.isFlagged)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
        ad.onCloseButton(null)
        at(10_000)
        assertEquals(EdgesUncovered, ad.state)
    }

    /** Item 15, option B: a person who needs hiding mid-ad covers it again until it ends. */
    @Test
    fun `a revealed ad is covered again when a later check flags it, and stays covered`() {
        val ad = cover()
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, ad.state)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(Covered, ad.state)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        assertTrue(ad.isFlagged)
    }

    @Test
    fun `a rewarded ad counts down instead of uncovering edges`() {
        val ad = cover(CloseButtonDelay.TEN, rewarded = true)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS), ad.state)
        at(30_000)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS - 30_000), ad.state)
        at(MAX_REWARDED_MILLIS)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `a rewarded ad's close button still gets a cut-out`() {
        val ad = cover(rewarded = true)
        at(5_000)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
    }

    @Test
    fun `rewarded found later uses the time the ad shows`() {
        val ad = cover(CloseButtonDelay.THIRTY)
        at(5_000)
        ad.onRewarded(remainingMillis = 15_000)
        assertEquals(RewardedCountdown(15_000), ad.state)
        at(19_999)
        assertEquals(RewardedCountdown(1), ad.state)
        at(20_000)
        assertEquals(Covered, ad.state)
        at(30_000)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `rewarded time is capped`() {
        val ad = cover()
        ad.onRewarded(remainingMillis = 10 * 60_000L)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS), ad.state)
        assertThrows<IllegalArgumentException> { ad.onRewarded(-1) }
    }

    @Test
    fun `safe and flagged checks apply to rewarded ads too`() {
        val safe = cover(rewarded = true)
        safe.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, safe.state)

        val flagged = cover(rewarded = true)
        flagged.onChecked(CheckResult.FLAGGED)
        at(1_000)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS - 1_000), flagged.state)
    }

    @Test
    fun `ad end is final`() {
        val ad = cover()
        ad.onCloseButton(button)
        ad.onAdEnded()
        assertEquals(Ended, ad.state)
        ad.onCloseButton(button)
        ad.onChecked(CheckResult.SAFE)
        ad.onRewarded()
        at(60_000)
        assertEquals(Ended, ad.state)
    }

    @Test
    fun `next change time lets the shield schedule a redraw`() {
        val ad = cover(CloseButtonDelay.TWENTY)
        assertEquals(START + 20_000, ad.nextChangeAtMillis)
        ad.onRewarded(5_000)
        assertEquals(START + 5_000, ad.nextChangeAtMillis)
        ad.onCloseButton(button)
        assertNull(ad.nextChangeAtMillis)
        ad.onCloseButton(null)
        at(25_000)
        assertNull(ad.nextChangeAtMillis)
    }

    @Test
    fun `the clock is read when the cover starts`() {
        clock.now = 1_000_000
        val ad = cover(CloseButtonDelay.TEN)
        clock.now = 1_009_999
        assertEquals(Covered, ad.state)
        clock.now = 1_010_000
        assertEquals(EdgesUncovered, ad.state)
    }

    private companion object {
        const val START = 50_000L
    }
}

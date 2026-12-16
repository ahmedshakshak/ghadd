package com.ghadd.core.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Phone review item 27: the "Close ad" button acts only on the user's tap. */
class AdExitTest {
    private var now = 50_000L
    private val exit = AdExit { now }

    @Test
    fun `it offers Close ad and waits for a tap`() {
        assertEquals(AdExitStage.OFFER_CLOSE, exit.stage)
        assertNull(exit.nextChangeAtMillis)
    }

    @Test
    fun `a tap sends Back, then Home is offered if the ad is still there`() {
        assertEquals(UserAction.BACK, exit.onCloseTapped())
        assertEquals(AdExitStage.CLOSING, exit.stage)
        assertEquals(now + AdExit.CHECK_MILLIS, exit.nextChangeAtMillis)
        now += AdExit.CHECK_MILLIS - 1
        assertEquals(AdExitStage.CLOSING, exit.stage)
        now += 1
        // The ad is still in front: its AdExit still exists.
        assertEquals(AdExitStage.OFFER_HOME, exit.stage)
        assertNull(exit.nextChangeAtMillis)
        assertEquals(UserAction.HOME, exit.onHomeTapped())
    }

    /** Only the two tap methods return an action; time alone changes nothing. The shield test checks no action is sent. */
    @Test
    fun `nothing changes without a tap, however long the ad stays`() {
        repeat(120) {
            now += 500
            assertEquals(AdExitStage.OFFER_CLOSE, exit.stage)
            assertNull(exit.nextChangeAtMillis)
        }
    }

    @Test
    fun `Home is not sent before Back was tried`() {
        assertNull(exit.onHomeTapped())
        exit.onCloseTapped()
        assertNull(exit.onHomeTapped(), "still closing")
    }

    @Test
    fun `a second tap while closing sends nothing, so it cannot leave the app too`() {
        assertEquals(UserAction.BACK, exit.onCloseTapped())
        now += 300
        assertNull(exit.onCloseTapped())
        now += AdExit.CHECK_MILLIS
        // Can't close yet: Back may be tried again.
        assertEquals(UserAction.BACK, exit.onCloseTapped())
        assertEquals(AdExitStage.CLOSING, exit.stage)
    }
}

package com.ghadd.feature.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRestoreTest {
    private val on = FilterIntent(wanted = true)
    private var consentAsked = 0

    private fun decide(
        intent: FilterIntent,
        consent: Boolean = true,
        otherVpn: Boolean = false,
        trigger: RestoreTrigger = RestoreTrigger.BACKGROUND,
    ) = FilterRestore.decide(trigger, intent, otherVpn) {
        consentAsked++
        consent
    }

    @Test
    fun `consent held brings the filter back`() {
        RestoreTrigger.entries.forEach { assertEquals(RestoreAction.START, decide(on, trigger = it)) }
    }

    @Test
    fun `consent not held tells the user once, outside the app`() {
        assertEquals(RestoreAction.TELL_STOPPED, decide(on, consent = false))
        assertEquals(RestoreAction.TELL_STOPPED, decide(on, consent = false, trigger = RestoreTrigger.BOOT))
        assertEquals(RestoreAction.NOTHING, decide(on.copy(told = true), consent = false))
        // Home shows the truth when the app is open.
        assertEquals(RestoreAction.NOTHING, decide(on, consent = false, trigger = RestoreTrigger.APP_OPENED))
    }

    @Test
    fun `a stop by the user is never undone`() {
        assertEquals(RestoreAction.NOTHING, decide(FilterIntent()))
        assertEquals(RestoreAction.NOTHING, decide(FilterIntent(pausedUntil = 10L, told = true)))
        assertEquals("no consent check without intent", 0, consentAsked)
    }

    @Test
    fun `a pause still running restarts the service, which keeps the pause`() {
        val paused = on.copy(pausedUntil = 2_000L)
        assertEquals(RestoreAction.START, decide(paused))
        assertEquals(2_000L, FilterRestore.pauseToKeep(paused, userStart = false, nowMillis = 1_000L))
    }

    @Test
    fun `a restore keeps a pause with no end, the user's own start ends it`() {
        val paused = on.copy(pausedUntil = FilterIntent.UNTIL_RESUMED)
        assertEquals(FilterIntent.UNTIL_RESUMED, FilterRestore.pauseToKeep(paused, userStart = false, nowMillis = 1_000L))
        assertNull(FilterRestore.pauseToKeep(paused, userStart = true, nowMillis = 1_000L))
    }

    @Test
    fun `an ended pause or the user's own start keeps no pause`() {
        val paused = on.copy(pausedUntil = 2_000L)
        assertNull(FilterRestore.pauseToKeep(paused, userStart = false, nowMillis = 2_000L))
        assertNull(FilterRestore.pauseToKeep(paused, userStart = true, nowMillis = 1_000L))
        assertNull(FilterRestore.pauseToKeep(on, userStart = false, nowMillis = 1_000L))
    }

    @Test
    fun `always-on still starts, and Android's own notice replaces ours`() {
        val alwaysOn = on.copy(alwaysOn = true)
        assertEquals(RestoreAction.START, decide(alwaysOn))
        assertEquals(RestoreAction.START, decide(alwaysOn, trigger = RestoreTrigger.BOOT))
        assertFalse(FilterRestore.postsStoppedNotice(alwaysOn))
        assertTrue(FilterRestore.postsStoppedNotice(on))
    }

    @Test
    fun `another vpn is left alone and never asked for consent`() {
        RestoreTrigger.entries.forEach { assertEquals(RestoreAction.OTHER_VPN, decide(on, otherVpn = true, trigger = it)) }
        // VpnService.prepare would take the VPN from the other app.
        assertEquals(0, consentAsked)
    }

    @Test
    fun `only a boot prepares Ghadd again`() {
        // Android forgets the prepared VPN app at reboot; until then Ghadd stays prepared after a kill.
        assertTrue(FilterRestore.preparesAt(RestoreTrigger.BOOT))
        assertFalse(FilterRestore.preparesAt(RestoreTrigger.BACKGROUND))
        assertFalse(FilterRestore.preparesAt(RestoreTrigger.APP_OPENED))
    }
}

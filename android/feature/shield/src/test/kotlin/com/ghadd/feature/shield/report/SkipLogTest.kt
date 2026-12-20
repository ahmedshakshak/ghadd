package com.ghadd.feature.shield.report

import com.ghadd.core.policy.SpecialCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Item 25: why events start no capture, in a few lines. */
class SkipLogTest {
    @Test
    fun `a line names the reason and the app`() {
        val log = SkipLog()
        assertEquals("skip paused com.facebook.katana", log.line(SkipReason.PAUSED, "com.facebook.katana", "com.facebook.katana", 0))
        assertEquals("skip front_app_unknown -", log.line(SkipReason.FRONT_APP_UNKNOWN, null, null, 0))
        assertEquals(
            "skip not_front_app com.facebook.katana front com.whatsapp",
            log.line(SkipReason.NOT_FRONT_APP, "com.facebook.katana", "com.whatsapp", 0),
        )
    }

    @Test
    fun `each reason and app is logged at most once per interval`() {
        val log = SkipLog(everyMillis = 2_000)
        val app = "com.facebook.katana"
        assertEquals("skip rate_limit $app", log.line(SkipReason.RATE_LIMIT, app, app, 1_000))
        assertNull(log.line(SkipReason.RATE_LIMIT, app, app, 2_999))
        // Another reason or another app has its own interval.
        assertEquals("skip capture_in_flight $app", log.line(SkipReason.CAPTURE_IN_FLIGHT, app, app, 1_500))
        assertEquals("skip rate_limit com.whatsapp", log.line(SkipReason.RATE_LIMIT, "com.whatsapp", app, 1_500))
        assertEquals("skip rate_limit $app", log.line(SkipReason.RATE_LIMIT, app, app, 3_000))
    }

    /** Decision 0059: a capture a special case started with Hide people while scrolling off. */
    @Test
    fun `a special case capture gets its own line, rate-limited like the skip lines`() {
        val log = SkipLog(everyMillis = 2_000)
        val app = "com.instagram.android"
        assertEquals("capture people_off sponsored $app", log.special(SpecialCase.SPONSORED, app, 1_000))
        assertNull(log.special(SpecialCase.SPONSORED, app, 2_999))
        assertEquals("capture people_off short_video $app", log.special(SpecialCase.SHORT_VIDEO, app, 1_500))
        assertEquals("capture people_off ad -", log.special(SpecialCase.AD, null, 1_500))
        // The skip line for the same app has its own interval.
        assertEquals("skip people_off $app", log.line(SkipReason.PEOPLE_OFF, app, app, 1_600))
        assertEquals("capture people_off sponsored $app", log.special(SpecialCase.SPONSORED, app, 3_000))
    }

    @Test
    fun `memory stays small however many apps send events`() {
        val log = SkipLog()
        repeat(SkipLog.MAX_KEYS * 3) { log.line(SkipReason.NOT_FRONT_APP, "app$it", null, 0) }
        assertEquals("skip not_front_app app0 front -", log.line(SkipReason.NOT_FRONT_APP, "app0", null, 0))
    }
}

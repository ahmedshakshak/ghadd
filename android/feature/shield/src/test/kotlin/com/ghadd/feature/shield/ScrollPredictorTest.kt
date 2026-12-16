package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 24, layer 3: where covers are between two measurements of a scroll. */
class ScrollPredictorTest {
    private val list = BoundingBox(0f, 200f, 1080f, 2200f)

    /** Scroll events with distances every 100 ms, the content moving up 150 px each time. */
    private fun ScrollPredictor.events(
        from: Long,
        count: Int,
        dy: Float = -150f,
    ): Long {
        var t = from
        repeat(count) {
            onScrollEvent(list, t)
            onMeasured(0f, dy, t)
            t += 100
        }
        return t - 100
    }

    @Test
    fun `one distance gives no velocity, two do`() {
        val p = ScrollPredictor()
        p.onScrollEvent(list, 1_000)
        p.onMeasured(0f, -150f, 1_000)
        assertFalse(p.usable(1_050))
        assertEquals(0f, p.offset(1_050, list).second)
        p.onScrollEvent(list, 1_100)
        p.onMeasured(0f, -150f, 1_100)
        assertTrue(p.usable(1_150))
        assertEquals("1.5 px/ms for 50 ms", -75f, p.offset(1_150, list).second, 0.01f)
    }

    @Test
    fun `the move is held after the last event, then fades out and stays bounded`() {
        val p = ScrollPredictor()
        val last = p.events(0, 4)
        val held = p.offset(last + ScrollPredictor.HOLD_MILLIS, list).second
        assertEquals(-1.5f * ScrollPredictor.HOLD_MILLIS, held, 0.01f)
        val later = p.offset(last + ScrollPredictor.HOLD_MILLIS + 1_000, list).second
        // The fade adds at most one time constant of motion.
        assertEquals(held - 1.5f * ScrollPredictor.FADE_MILLIS, later, 1f)
        assertFalse(p.moving(last + ScrollPredictor.HOLD_MILLIS + 1_000))
    }

    @Test
    fun `the move never exceeds three quarters of the list`() {
        val p = ScrollPredictor()
        var t = 0L
        repeat(30) {
            p.onScrollEvent(list, t)
            p.onMeasured(0f, -900f, t)
            t += 100
        }
        p.onChecked(t - 100)
        val y = p.offset(t + 2_000, list).second
        assertEquals(-list.height * ScrollPredictor.MAX_SHARE, y, 0.01f)
    }

    @Test
    fun `the frame shift gives the velocity only when no distance was measured meanwhile`() {
        val p = ScrollPredictor()
        p.onScrollEvent(list, 1_000)
        p.onImageShift(0f, -340f, 700, 1_040)
        p.onChecked(1_040)
        p.onScrollEvent(list, 1_100)
        assertTrue(p.fromImage)
        assertEquals(-100f, p.offset(1_140, list).second, 0.01f)

        val measured = ScrollPredictor()
        measured.events(0, 3, dy = -100f)
        measured.onImageShift(0f, -900f, 50, 300)
        assertFalse("distances are more exact", measured.fromImage)
    }

    @Test
    fun `views that measure the move pause the prediction`() {
        val p = ScrollPredictor()
        val last = p.events(0, 3)
        p.onAnchored(last + 10)
        assertFalse(p.usable(last + 30))
        assertEquals(0f, p.offset(last + 30, list).second)
        assertTrue(p.usable(last + 10 + ScrollPredictor.ANCHOR_FRESH_MILLIS + 1))
    }

    @Test
    fun `another list, or a new gesture after a pause, starts without a velocity`() {
        val p = ScrollPredictor()
        val last = p.events(0, 3)
        p.onScrollEvent(BoundingBox(0f, 800f, 1080f, 1100f), last + 50)
        assertFalse(p.usable(last + 60))
        val q = ScrollPredictor()
        val end = q.events(0, 3)
        q.onScrollEvent(list, end + ScrollPredictor.QUIET_MILLIS + 1)
        assertFalse(q.usable(end + ScrollPredictor.QUIET_MILLIS + 10))
    }

    /** A distance reports the move since the event before it; a screenshot taken meanwhile already shows part of it. */
    @Test
    fun `distances after a screenshot count from their event times`() {
        val p = ScrollPredictor()
        assertEquals(null, p.measuredSince(0))
        p.events(0, 3)
        assertEquals("half of the event at 200", -75f, p.measuredSince(150)!!.second, 0.01f)
        assertEquals(0f, p.measuredSince(250)!!.second)
        assertEquals("before the first event: its later half, then two more", -375f, p.measuredSince(-50)!!.second, 0.01f)
    }

    /** Chrome reports distances: a frame shift between two captures there never sets the velocity. */
    @Test
    fun `a view that reports distances ignores the frame shift`() {
        val p = ScrollPredictor()
        p.events(0, 1)
        p.onScrollEvent(list, 1_000)
        p.onImageShift(0f, -500f, 900, 1_200)
        assertFalse(p.fromImage)
        assertFalse(p.usable(1_250))
    }

    /** Lean toward hiding: a moved cover reaches back to where the list may have stopped. */
    @Test
    fun `a predicted cover stretches back by the move since the last event`() {
        val p = ScrollPredictor()
        val last = p.events(0, 3)
        val box = BoundingBox(100f, 500f, 500f, 1100f)
        val now = last + 100
        val offset = p.offset(now, list)
        assertEquals(-150f, offset.second, 0.01f)
        val cover = p.cover(box, offset, now)
        assertEquals("leading edge moved, plus a little and 40 ms ahead", 500f - 150f - 15f - 1.5f * 40f, cover.top, 0.01f)
        assertEquals("trailing edge still where the last event put it", 1100f + 15f, cover.bottom, 0.01f)
        assertEquals(box.left, cover.left, 0.01f)
        // A list that stopped at its last event stays covered however far the prediction runs.
        val later = last + 400
        val stopped = p.cover(box, p.offset(later, list), later)
        assertTrue(stopped.bottom >= box.bottom && stopped.top <= box.top)
    }
}

package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TrackerTest {
    private fun box(
        x: Float,
        y: Float,
        size: Float = 100f,
    ) = BoundingBox(x, y, x + size, y + size)

    @Test
    fun `new detections get increasing ids`() {
        val tracker = Tracker()
        val tracks = tracker.update(listOf(box(0f, 0f), box(500f, 0f)))
        assertEquals(listOf(1, 2), tracks.map { it.id })
        assertTrue(tracks.all { it.needsClassification && it.isVisible && it.framesSeen == 1 })
    }

    @Test
    fun `a moving person keeps the same id`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f), box(500f, 0f)))
        tracker.update(listOf(box(520f, 10f), box(20f, 10f)))
        val tracks = tracker.update(listOf(box(40f, 20f), box(540f, 20f)))
        assertEquals(listOf(1, 2), tracks.map { it.id })
        assertEquals(box(40f, 20f), tracks[0].box)
        assertEquals(box(540f, 20f), tracks[1].box)
        assertEquals(3, tracks[0].framesSeen)
    }

    @Test
    fun `low overlap starts a new track`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        // IoU of a 100 px box moved 80 px is 20 / 180, below 0.3.
        val tracks = tracker.update(listOf(box(80f, 0f)))
        assertEquals(listOf(1, 2), tracks.map { it.id })
        assertFalse(tracks[0].isVisible)
        assertEquals(1, tracks[0].missedFrames)
    }

    @Test
    fun `best overlap wins when two tracks compete`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f), box(60f, 0f)))
        // IoU 0.48 with track 1 and 0.6 with track 2: both pass the threshold.
        val tracks = tracker.update(listOf(box(35f, 0f)))
        val matched = tracks.single { it.isVisible }
        assertEquals(2, matched.id)
        assertEquals(2, tracks.size)
    }

    @Test
    fun `ties go to the older track`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f), box(40f, 0f)))
        // Equal IoU with both tracks.
        val tracks = tracker.update(listOf(box(20f, 0f)))
        assertEquals(1, tracks.single { it.isVisible }.id)
    }

    @Test
    fun `tracks expire after the missed frame limit`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES - 1) { tracker.update(emptyList()) }
        assertEquals(1, tracker.tracks.size)
        assertEquals(Tracker.EXPIRE_AFTER_MISSED_FRAMES - 1, tracker.tracks[0].missedFrames)
        tracker.update(emptyList())
        assertTrue(tracker.tracks.isEmpty())
    }

    @Test
    fun `a person seen again before expiry keeps id and classification`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.95f)
        tracker.update(emptyList())
        val track = tracker.update(listOf(box(5f, 5f))).single()
        assertEquals(1, track.id)
        assertEquals(0, track.missedFrames)
        assertEquals(Gender.MALE, track.gender)
        assertFalse(track.needsClassification)
    }

    @Test
    fun `ids are not reused after expiry or reset`() {
        val tracker = Tracker(expireAfterMissedFrames = 1)
        tracker.update(listOf(box(0f, 0f)))
        tracker.update(emptyList())
        assertEquals(2, tracker.update(listOf(box(0f, 0f))).single().id)
        tracker.reset()
        assertTrue(tracker.tracks.isEmpty())
        assertEquals(3, tracker.update(listOf(box(0f, 0f))).single().id)
    }

    @Test
    fun `classification clears the flag until it is stale`() {
        val tracker = Tracker(reclassifyAfterFrames = 3)
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(tracker.classify(1, Gender.FEMALE, 0.9f))
        val track = tracker.tracks.single()
        assertFalse(track.needsClassification)
        assertEquals(0L, track.classifiedAtFrame)
        tracker.update(listOf(box(0f, 0f)))
        tracker.update(listOf(box(0f, 0f)))
        assertFalse(track.needsClassification)
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification)
    }

    @Test
    fun `a high-confidence answer is kept until the box changes a lot`() {
        val tracker = Tracker(reclassifyAfterFrames = 2)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.FEMALE, 0.97f)
        val track = tracker.tracks.single()
        repeat(5) {
            tracker.update(listOf(box(0f, 0f, 110f)))
            assertFalse(track.needsClassification)
        }
        // Scrolled into full view: 1.6 times the area it was classified at.
        tracker.update(listOf(box(0f, 0f, 127f)))
        assertTrue(track.needsClassification)
    }

    @Test
    fun `a known scroll moves tracks with the content and keeps their ids`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 1000f), box(600f, 100f)))
        tracker.classify(1, Gender.FEMALE, 0.97f)
        // The page scrolled 400 px up between frames; IoU without the shift would be 0.
        tracker.shift(0f, -400f, region = BoundingBox(0f, 136f, 500f, 2400f), visible = null)
        val tracks = tracker.update(listOf(box(0f, 600f)))
        val moved = tracks.single { it.isVisible }
        assertEquals(1, moved.id)
        assertEquals(2, moved.framesSeen)
        assertFalse(moved.needsClassification)
        // The track outside the scrolled region did not move.
        assertEquals(box(600f, 100f), tracks.single { it.id == 2 }.box)
    }

    @Test
    fun `tracks shifted off the screen are dropped`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 200f), box(0f, 1500f)))
        tracker.shift(0f, -1000f, region = null, visible = BoundingBox(0f, 136f, 1080f, 2400f))
        assertEquals(listOf(2), tracker.tracks.map { it.id })
        assertEquals(box(0f, 500f), tracker.tracks.single().box)
    }

    @Test
    fun `after an unknown move only tracks seen in the last frame are kept`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f), box(500f, 0f)))
        tracker.update(listOf(box(0f, 0f)))
        tracker.dropMissed()
        assertEquals(listOf(1), tracker.tracks.map { it.id })
    }

    @Test
    fun `low confidence is re-classified on the next frame`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.6f)
        assertFalse(tracker.tracks.single().needsClassification)
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(tracker.tracks.single().needsClassification)
    }

    @Test
    fun `missed tracks are not flagged for classification`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.update(emptyList())
        assertFalse(tracker.tracks.single().needsClassification)
    }

    @Test
    fun `classify on a gone track returns false`() {
        val tracker = Tracker()
        assertFalse(tracker.classify(42, Gender.MALE, 0.9f))
    }

    @Test
    fun `track decision uses the hide policy`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.95f)
        val track = tracker.tracks.single()
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        tracker.update(listOf(box(0f, 0f)))
        assertEquals(HideDecision.SHOW, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.MEN, hideAllPeople = false))
    }

    @Test
    fun `same input gives the same output`() {
        val frames =
            listOf(
                listOf(box(0f, 0f), box(50f, 0f), box(300f, 300f)),
                listOf(box(30f, 0f), box(10f, 0f)),
                listOf(box(300f, 310f), box(700f, 0f)),
            )

        fun run(): List<String> {
            val tracker = Tracker()
            return frames.flatMap { frame -> tracker.update(frame).map { "${it.id}:${it.box}:${it.missedFrames}" } }
        }
        assertEquals(run(), run())
    }

    @Test
    fun `update returns the same list and reuses track objects`() {
        val tracker = Tracker()
        val first = tracker.update(listOf(box(0f, 0f)))
        val track = first.single()
        val second = tracker.update(listOf(box(1f, 1f)))
        assertSame(first, second)
        assertSame(track, second.single())
    }

    @Test
    fun `many detections grow the buffers`() {
        val tracker = Tracker()
        val boxes = (0 until 40).map { box(it * 200f, 0f) }
        assertEquals(40, tracker.update(boxes).size)
        assertEquals((1..40).toList(), tracker.update(boxes).map { it.id })
    }

    @Test
    fun `bad parameters are rejected`() {
        assertThrows<IllegalArgumentException> { Tracker(iouThreshold = 0f) }
        assertThrows<IllegalArgumentException> { Tracker(expireAfterMissedFrames = 0) }
        assertThrows<IllegalArgumentException> { Tracker(reclassifyAfterFrames = 0) }
        assertThrows<IllegalArgumentException> { Tracker().classify(1, Gender.MALE, 2f) }
    }
}

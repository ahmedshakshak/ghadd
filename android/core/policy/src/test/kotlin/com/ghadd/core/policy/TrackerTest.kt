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
        tracker.classify(1, Gender.MALE, 0.96f)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.96f)
        tracker.update(emptyList())
        val track = tracker.update(listOf(box(5f, 5f))).single()
        assertEquals(1, track.id)
        assertEquals(0, track.missedFrames)
        assertEquals(Gender.MALE, track.gender)
        assertEquals(Votes(topMale = 0.96f, sureMale = 2), track.votes)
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
        assertTrue(tracker.classify(1, Gender.FEMALE, 0.93f))
        val track = tracker.tracks.single()
        assertFalse(track.needsClassification)
        assertEquals(0L, track.classifiedAtFrame)
        tracker.update(listOf(box(0f, 0f)))
        // One sure answer is not settled: the next capture is asked for a second vote.
        assertTrue(track.needsClassification)
        tracker.classify(1, Gender.FEMALE, 0.93f)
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
        tracker.update(listOf(box(0f, 1000f), box(600f, 100f)))
        tracker.classify(1, Gender.FEMALE, 0.97f)
        // The page scrolled 400 px up between frames; IoU without the shift would be 0.
        tracker.shift(0f, -400f, region = BoundingBox(0f, 136f, 500f, 2400f), visible = null)
        val tracks = tracker.update(listOf(box(0f, 600f)))
        val moved = tracks.single { it.isVisible }
        assertEquals(1, moved.id)
        assertEquals(3, moved.framesSeen)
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
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        tracker.classify(1, Gender.MALE, 0.95f)
        assertEquals(HideDecision.SHOW, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.MEN, hideAllPeople = false))
    }

    @Test
    fun `two answers for the same capture are one vote`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.99f)
        tracker.classify(1, Gender.MALE, 0.99f)
        val track = tracker.tracks.single()
        assertEquals(1, track.votes.sureMale)
        tracker.update(listOf(box(0f, 0f)))
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        // A second answer for that same capture still sets the sticky flag.
        tracker.classify(1, Gender.FEMALE, 0.99f)
        tracker.classify(1, Gender.MALE, 0.99f)
        assertEquals(Votes(topFemale = 0.99f, topMale = 0.99f, sureFemale = 1, sureMale = 1), track.votes)
        assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `a revealed person is hidden for good after one target answer`() {
        val tracker = Tracker(reclassifyAfterFrames = 1)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.93f)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.93f)
        val track = tracker.tracks.single()
        assertEquals(HideDecision.SHOW, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification)
        tracker.classify(1, Gender.FEMALE, 0.75f)
        repeat(5) {
            tracker.update(listOf(box(0f, 0f)))
            tracker.classify(1, Gender.MALE, 0.99f)
            assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        }
    }

    @Test
    fun `an unsettled person is asked again on every frame, a settled one is not`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.99f)
        val track = tracker.tracks.single()
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification, "one sure vote is not enough")
        tracker.classify(1, Gender.MALE, 0.9f)
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification, "a weaker answer is no vote")
        tracker.classify(1, Gender.MALE, 0.99f)
        tracker.update(listOf(box(0f, 0f)))
        assertFalse(track.needsClassification)
    }

    @Test
    fun `Marie Curie - hidden, expired, found again, one MALE 0,88 answer - stays hidden`() {
        val tracker = Tracker()
        val portrait = BoundingBox(213f, 620f, 869f, 1512f)
        tracker.update(listOf(portrait))
        tracker.classify(1, Gender.FEMALE, 0.8f)
        val first = tracker.tracks.single()
        assertEquals(HideDecision.HIDE, first.decide(GenderTarget.WOMEN, hideAllPeople = false))
        // Behind the address-bar keyboard: missed until the track expires.
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        assertTrue(tracker.tracks.isEmpty())
        // Found again as a new track, a little off, and the classifier now says MALE 0.88.
        val again = tracker.update(listOf(BoundingBox(220f, 640f, 860f, 1500f))).single()
        assertEquals(2, again.id)
        tracker.classify(2, Gender.MALE, 0.88f)
        assertEquals(HideDecision.HIDE, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
        // Even two sure MALE answers do not reveal her: the old track voted FEMALE.
        repeat(3) {
            tracker.update(listOf(BoundingBox(220f, 640f, 860f, 1500f)))
            tracker.classify(2, Gender.MALE, 0.99f)
        }
        assertTrue(again.votes.female)
        assertEquals(HideDecision.HIDE, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `Marie Curie with no earlier answer - a new track with one MALE 0,88 answer stays hidden`() {
        val tracker = Tracker()
        val track = tracker.update(listOf(box(0f, 0f))).single()
        tracker.classify(1, Gender.MALE, 0.88f)
        repeat(3) {
            tracker.update(listOf(box(0f, 0f)))
            assertEquals(HideDecision.HIDE, track.decide(GenderTarget.WOMEN, hideAllPeople = false))
        }
    }

    @Test
    fun `a new track never starts revealable, even where a revealed person left`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.99f)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.99f)
        assertEquals(HideDecision.SHOW, tracker.tracks.single().decide(GenderTarget.WOMEN, hideAllPeople = false))
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        val again = tracker.update(listOf(box(0f, 0f))).single()
        assertEquals(Votes(topMale = 0.99f), again.votes)
        assertEquals(HideDecision.HIDE, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
        tracker.classify(again.id, Gender.MALE, 0.99f)
        assertEquals(HideDecision.HIDE, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(again.id, Gender.MALE, 0.99f)
        assertEquals(HideDecision.SHOW, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `a person scrolled off and back takes over the sticky votes`() {
        val tracker = Tracker()
        val screen = BoundingBox(0f, 136f, 1080f, 2400f)
        tracker.update(listOf(box(100f, 600f, 500f)))
        tracker.classify(1, Gender.FEMALE, 0.7f)
        // Scrolled 1500 px down: the track leaves the screen and is remembered where the content went.
        tracker.shift(0f, -1500f, region = screen, visible = screen)
        assertTrue(tracker.tracks.isEmpty())
        tracker.update(emptyList())
        // Scrolled back: the remembered box moves back too, though it was outside the scrolled view.
        tracker.shift(0f, 1500f, region = screen, visible = screen)
        val again = tracker.update(listOf(box(110f, 610f, 500f))).single()
        assertTrue(again.votes.female)
        assertEquals(HideDecision.HIDE, again.decide(GenderTarget.WOMEN, hideAllPeople = false))
    }

    @Test
    fun `a remembered box beside the scrolled view does not move`() {
        val tracker = Tracker()
        tracker.update(listOf(box(700f, 600f, 300f)))
        tracker.classify(1, Gender.FEMALE, 0.9f)
        tracker.dropMissed()
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        // A list on the left half scrolls; the person was on the right half.
        tracker.shift(0f, -500f, region = BoundingBox(0f, 136f, 540f, 2400f), visible = null)
        assertTrue(
            tracker
                .update(listOf(box(700f, 600f, 300f)))
                .single()
                .votes.female,
        )
    }

    @Test
    fun `a partial box inside the one who left takes over the votes at once`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 1000f, 400f)))
        tracker.classify(1, Gender.FEMALE, 0.9f)
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        // Coming in from the bottom edge: a quarter first (IoU 0.25). It lies inside her old box, so it
        // takes over her votes at once (2026-12-20), not only once the overlap reaches 0.3.
        val partial = tracker.update(listOf(BoundingBox(0f, 1300f, 400f, 1400f))).single()
        assertTrue(partial.votes.female)
        tracker.update(listOf(BoundingBox(0f, 1180f, 400f, 1400f)))
        assertEquals(partial, tracker.tracks.single())
        assertTrue(partial.votes.female)
    }

    @Test
    fun `a person on screen with the one who left does not take over their votes`() {
        val tracker = Tracker()
        // Two people side by side, overlapping (IoU about 0.33).
        tracker.update(listOf(box(0f, 0f), box(50f, 0f)))
        tracker.classify(1, Gender.FEMALE, 0.99f)
        tracker.classify(2, Gender.MALE, 0.99f)
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(listOf(box(50f, 0f))) }
        val man = tracker.tracks.single()
        assertEquals(2, man.id)
        assertFalse(man.votes.female)
    }

    @Test
    fun `the memory of a track that left fades`() {
        var now = 0L
        val tracker = Tracker(rememberLeftMillis = 10_000L, clock = { now })
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.FEMALE, 0.99f)
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        // Many captures do not wear the memory out; time does.
        repeat(40) { tracker.update(emptyList()) }
        now = 10_000L
        val again = tracker.update(listOf(box(0f, 0f))).single()
        assertTrue(again.votes.female)
        tracker.dropMissed()
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        // The new track left too, at 10 s; its own memory lasts until 20 s.
        now = 20_001L
        assertFalse(
            tracker
                .update(listOf(box(0f, 0f)))
                .single()
                .votes.female,
        )
    }

    @Test
    fun `reset forgets tracks that left`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.FEMALE, 0.99f)
        tracker.dropMissed()
        tracker.update(emptyList())
        tracker.dropMissed()
        tracker.reset()
        assertEquals(Votes.NONE, tracker.update(listOf(box(0f, 0f))).single().votes)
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

    /** Decision 0053: a person shown on agreeing heads is provisional. */
    @Test
    fun `a provisional track is asked again on each capture until a second sure vote`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.97f, AnswerSource.FACE, agreement = 0.95f)
        val track = tracker.tracks.single()
        assertEquals(HideRule.AGREEING_HEADS, track.rule(GenderTarget.WOMEN, false))
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification)
        // A weak answer keeps the person shown, and the next capture asks again.
        tracker.classify(1, Gender.MALE, 0.8f, AnswerSource.FACE, agreement = 0.8f)
        assertEquals(HideRule.AGREEING_HEADS, track.rule(GenderTarget.WOMEN, false))
        tracker.update(listOf(box(0f, 0f)))
        assertTrue(track.needsClassification)
        tracker.classify(1, Gender.MALE, 0.96f)
        assertEquals(HideRule.TWO_SURE_VOTES, track.rule(GenderTarget.WOMEN, false))
        // A settled track follows the 0039 rules again: a sure answer and the same box ask nothing.
        tracker.update(listOf(box(0f, 0f)))
        assertFalse(track.needsClassification)
    }

    @Test
    fun `agreeing heads count on a track's first capture only`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.8f)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.97f, AnswerSource.FACE, agreement = 0.95f)
        val track = tracker.tracks.single()
        assertEquals(Votes(topMale = 0.97f, sureMale = 1), track.votes)
        assertEquals(HideRule.NOT_SURE_YET, track.rule(GenderTarget.WOMEN, false))
    }

    @Test
    fun `a person found again uses agreeing heads on their own first capture, never from memory`() {
        var now = 0L
        val tracker = Tracker(clock = { now })
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.97f, AnswerSource.FACE, agreement = 0.95f)
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        now += 1_000L
        val again = tracker.update(listOf(box(5f, 5f))).single()
        assertEquals(2, again.id)
        assertEquals(Votes(topMale = 0.97f), again.votes)
        assertEquals(HideRule.NOT_SURE_YET, again.rule(GenderTarget.WOMEN, false))
        tracker.classify(2, Gender.MALE, 0.96f, AnswerSource.FACE, agreement = 0.93f)
        assertEquals(HideRule.AGREEING_HEADS, again.rule(GenderTarget.WOMEN, false))
    }

    @Test
    fun `with agreeing heads off the tracker records none`() {
        val tracker = Tracker(agreeingHeads = false)
        tracker.update(listOf(box(0f, 0f)))
        tracker.classify(1, Gender.MALE, 0.97f, AnswerSource.FACE, agreement = 0.95f)
        val track = tracker.tracks.single()
        assertEquals(Votes(topMale = 0.97f, sureMale = 1), track.votes)
        assertEquals(HideRule.NOT_SURE_YET, track.rule(GenderTarget.WOMEN, false))
    }

    @Test
    fun `bad parameters are rejected`() {
        assertThrows<IllegalArgumentException> { Tracker(iouThreshold = 0f) }
        assertThrows<IllegalArgumentException> { Tracker(expireAfterMissedFrames = 0) }
        assertThrows<IllegalArgumentException> { Tracker(reclassifyAfterFrames = 0) }
        assertThrows<IllegalArgumentException> { Tracker(rememberLeftMillis = -1L) }
        assertThrows<IllegalArgumentException> { Tracker(inheritIou = 0f) }
        assertThrows<IllegalArgumentException> { Tracker().classify(1, Gender.MALE, 2f) }
        assertThrows<IllegalArgumentException> { Tracker().classify(1, Gender.MALE, 0.9f, agreement = -0.1f) }
    }

    /** 2026-12-20: her head scrolled off the top. The rest of her is the same person, still hidden. */
    @Test
    fun `a person whose head scrolled off keeps her id and her target vote`() {
        val tracker = Tracker()
        tracker.update(listOf(BoundingBox(100f, 300f, 400f, 1900f)))
        tracker.classify(1, Gender.FEMALE, 0.98f)
        // A scroll of 1,400 px up. The track moves with it; the detector now sees only her lower body.
        tracker.shift(0f, -1400f, null, null)
        val body = BoundingBox(110f, 0f, 390f, 480f)
        assertTrue(body.iou(BoundingBox(100f, -1100f, 400f, 500f)) < Tracker.IOU_THRESHOLD, "overlap alone would start a new track")
        val tracks = tracker.update(listOf(body))
        assertEquals(listOf(1), tracks.map { it.id })
        assertEquals(body, tracks.single().box)
        assertTrue(HidePolicy.targetVoted(tracks.single().votes, GenderTarget.WOMEN))
    }

    @Test
    fun `a box inside a track that left takes over her votes`() {
        val tracker = Tracker()
        tracker.update(listOf(BoundingBox(100f, 0f, 400f, 1000f)))
        tracker.classify(1, Gender.FEMALE, 0.98f)
        repeat(Tracker.EXPIRE_AFTER_MISSED_FRAMES) { tracker.update(emptyList()) }
        val tracks = tracker.update(listOf(BoundingBox(120f, 500f, 380f, 950f)))
        assertTrue(tracks.single().id > 1)
        assertTrue(HidePolicy.targetVoted(tracks.single().votes, GenderTarget.WOMEN))
    }

    @Test
    fun `two people side by side are not merged by the inside rule`() {
        val tracker = Tracker()
        tracker.update(listOf(BoundingBox(0f, 0f, 300f, 900f)))
        val tracks = tracker.update(listOf(BoundingBox(20f, 0f, 300f, 900f), BoundingBox(600f, 0f, 900f, 900f)))
        assertEquals(listOf(1, 2), tracks.map { it.id })
    }

    @Test
    fun `a missed person is followed for a while, then expires as usual`() {
        val tracker = Tracker()
        val track = tracker.update(listOf(box(0f, 0f))).single()
        repeat(Tracker.MAX_FOLLOWED_FRAMES) { i ->
            tracker.update(emptyList())
            assertFalse(track.isFollowed)
            tracker.follow(track, box(0f, 10f * (i + 1)))
            assertTrue(track.isFollowed)
        }
        tracker.update(emptyList())
        assertFalse(track.canFollow)
        tracker.update(emptyList())
        assertEquals(1, tracker.tracks.size)
        tracker.update(emptyList())
        assertTrue(tracker.tracks.isEmpty())
    }

    @Test
    fun `a followed person found again is the same person`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.update(emptyList())
        tracker.follow(tracker.tracks.single(), box(0f, 300f))
        val found = tracker.update(listOf(box(0f, 310f))).single()
        assertEquals(1, found.id)
        assertTrue(found.isVisible)
        assertFalse(found.isFollowed)
    }

    @Test
    fun `a person not followed in one frame cannot be followed in the next`() {
        val tracker = Tracker()
        tracker.update(listOf(box(0f, 0f)))
        tracker.update(emptyList())
        tracker.update(emptyList())
        assertFalse(tracker.tracks.single().canFollow)
    }
}

package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.Tracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Decision 0039, amended 2026-12-22: a covered person the detector misses while the list scrolls keeps
 * their cover, placed by their picture. The scroll events are wrong on purpose, as in Ahmed's report.
 */
class FollowMissedTest {
    private val scale = 2.25f
    private val bar = 80
    private val feed = SyntheticFeed(480, 6_000, seed = 11)
    private val person = BoundingBox(300f, 900f, 560f, 1500f)
    private val detector = FakePersonDetector(listOf(Detection(person, 0.3f)))
    private val classifier = FakeGenderClassifier().apply { answer = { GenderResult(Gender.FEMALE, 0.9f) } }
    private val analyzer = FrameAnalyzer(detector, classifier)

    private fun frame(
        scroll: Int,
        overlay: Boolean = false,
        page: SyntheticFeed = feed,
    ) = PixelFrame().apply {
        reset(480, 1000, screenScale = scale, includesOverlay = overlay)
        page.paint(this, scroll, bar)
    }

    private fun request(dy: Float) =
        AnalysisRequest(
            GenderTarget.WOMEN,
            hideAllPeople = false,
            HideStyle.COVER,
            epoch = 1,
            motion = FrameMotion(0f, dy, BoundingBox(0f, bar * scale, 1080f, 2250f)),
        )

    private fun BoundingBox.down(rows: Int) = BoundingBox(left, top + rows * scale, right, bottom + rows * scale)

    private fun assertAt(
        expected: BoundingBox,
        actual: BoundingBox,
    ) {
        assertEquals(expected.top, actual.top, scale)
        assertEquals(expected.bottom, actual.bottom, scale)
        assertEquals(expected.left, actual.left, 0f)
    }

    @Test
    fun `a woman missed while scrolling stays covered where her picture is, not where the events say`() {
        val first = analyzer.analyze(frame(1_000), request(0f)).hidden.single()
        detector.detections = emptyList()
        // The page moved 106 rows (238 px) down; the events said 618 px.
        val second = analyzer.analyze(frame(894), request(618f)).hidden.single()
        assertEquals(first.trackId, second.trackId)
        assertFalse(second.confirmed)
        assertAt(person.down(106), second.box)
        // Missed again, and the page moved back up.
        val third = analyzer.analyze(frame(934), request(-30f)).hidden.single()
        assertAt(person.down(66), third.box)
        // Found again: the same person, with no new check.
        detector.detections = listOf(Detection(person.down(80), 0.3f))
        val found = analyzer.analyze(frame(920), request(30f)).hidden.single()
        assertEquals(first.trackId, found.trackId)
        assertTrue(found.confirmed)
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `the cover goes after a few misses in a row`() {
        analyzer.analyze(frame(1_000), request(0f))
        detector.detections = emptyList()
        repeat(Tracker.MAX_FOLLOWED_FRAMES) { i ->
            assertEquals(1, analyzer.analyze(frame(990 - 10 * i), request(20f)).hidden.size)
        }
        assertTrue(analyzer.analyze(frame(900), request(20f)).hidden.isEmpty())
    }

    @Test
    fun `the cover goes when another picture is in its place`() {
        analyzer.analyze(frame(1_000), request(0f))
        detector.detections = emptyList()
        val other = SyntheticFeed(480, 6_000, seed = 99)
        assertTrue(analyzer.analyze(frame(1_000, page = other), request(30f)).hidden.isEmpty())
    }

    @Test
    fun `the same person found under a new track is covered once`() {
        analyzer.analyze(frame(1_000), request(0f))
        // Found again, too far from where the events put her: a new track.
        detector.detections = listOf(Detection(person.down(-300), 0.3f))
        val hidden = analyzer.analyze(frame(1_300), request(200f)).hidden
        assertEquals(1, hidden.size)
        assertTrue(hidden.single().confirmed)
    }

    @Test
    fun `a plain picture, or our own cover in the frame, is not followed`() {
        val plain = FrameMemory()
        repeat(2) { i ->
            plain.matchesLast(
                PixelFrame().apply {
                    reset(480, 1000, screenScale = scale)
                    pixels[0] = i
                },
            )
        }
        assertNull(plain.follow(person, FrameMotion(0f, 50f)))
        val covered = FrameMemory()
        covered.matchesLast(frame(1_000, overlay = true))
        covered.matchesLast(frame(980, overlay = true))
        assertNull(covered.follow(person, FrameMotion(0f, 45f)))
    }

    @Test
    fun `a carousel moved sideways is followed sideways`() {
        val shades = Random(5).let { random -> IntArray(40 * 90) { random.nextInt(30, 220) } }

        // Patches of 12 x 12 pixels, each with its own shade: no row or column repeats.
        fun patches(shiftX: Int) =
            PixelFrame().apply {
                reset(480, 1000, screenScale = scale)
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val column = Math.floorMod(x - shiftX, width) / 12
                        pixels[y * width + x] = SyntheticFeed.gray(shades[y / 12 * 40 + column])
                    }
                }
            }
        val memory = FrameMemory()
        memory.matchesLast(patches(0))
        memory.matchesLast(patches(40))
        val now = memory.follow(person, FrameMotion(60f, 0f))
        assertEquals(person.left + 40 * scale, now!!.left, scale)
        assertEquals(person.top, now.top, 0f)
    }
}

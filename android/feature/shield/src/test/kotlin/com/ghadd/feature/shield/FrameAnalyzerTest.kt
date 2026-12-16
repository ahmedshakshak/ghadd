package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameAnalyzerTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
    private val detector = FakePersonDetector(listOf(Detection(person, 0.9f)))
    private val classifier = FakeGenderClassifier()
    private val analyzer = FrameAnalyzer(detector, classifier)

    private fun request(
        target: GenderTarget = GenderTarget.WOMEN,
        hideAll: Boolean = false,
        style: HideStyle = HideStyle.COVER,
        epoch: Int = 1,
        held: List<BoundingBox> = emptyList(),
        glyph: Boolean = false,
        motion: FrameMotion = FrameMotion.NONE,
    ) = AnalysisRequest(target, hideAll, style, epoch, held, glyph, motion)

    /** The screen changed: one pixel differs, so the analyzer runs the models again. */
    private fun changed(): PixelFrame = frame.also { it.pixels[0] = it.pixels[0] + 1 }

    @Test
    fun `a confident non-target person is hidden on the first frame and shown on the second`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
        val first = analyzer.analyze(frame, request())
        assertEquals(listOf(person), first.hidden.map { it.box })
        assertEquals(1, first.people)
        val second = analyzer.analyze(frame, request())
        assertTrue(second.hidden.isEmpty())
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `a target person stays hidden`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
        repeat(3) { assertEquals(1, analyzer.analyze(frame, request()).hidden.size) }
    }

    @Test
    fun `an uncertain person stays hidden and is classified again every frame`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.6f) }
        repeat(3) { assertEquals(1, analyzer.analyze(changed(), request()).hidden.size) }
        assertEquals(3, classifier.classified.size)
    }

    @Test
    fun `an unchanged frame skips the detector and the classifier`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.6f) }
        val first = analyzer.analyze(frame, request())
        val second = analyzer.analyze(frame, request())
        assertEquals(1, detector.calls)
        assertEquals(1, classifier.classified.size)
        assertEquals(first.hidden.map { it.trackId }, second.hidden.map { it.trackId })
        assertEquals(0L, second.times.detectorNanos)
        analyzer.analyze(changed(), request())
        assertEquals(2, detector.calls)
        assertEquals(2, classifier.classified.size)
    }

    @Test
    fun `a person missed on a still screen keeps the cover once`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
        val first = analyzer.analyze(frame, request()).hidden.single()
        detector.detections = emptyList()
        val second = analyzer.analyze(changed(), request()).hidden.single()
        assertEquals(first.trackId, second.trackId)
        assertFalse(second.confirmed)
        assertEquals(person, second.box)
        // Missed again: the cover goes.
        assertTrue(analyzer.analyze(changed(), request()).hidden.isEmpty())
    }

    @Test
    fun `a person missed where the pixels changed is not kept, even before any scroll event`() {
        analyzer.analyze(frame, request())
        detector.detections = emptyList()
        // The photo moved away, but no scroll event has arrived yet: the box now shows other pixels.
        val moved = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
        moved.pixels.fill(0xFF_F0_F0_F0.toInt())
        assertTrue(analyzer.analyze(moved, request()).hidden.isEmpty())
    }

    @Test
    fun `a person missed after a known scroll is not kept, but the track follows the content`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
        val first = analyzer.analyze(frame, request()).hidden.single()
        detector.detections = emptyList()
        val scrolled = FrameMotion(0f, -150f, region = null)
        assertTrue(analyzer.analyze(changed(), request(motion = scrolled)).hidden.isEmpty())
        // Found again where the content moved: the same track, so no new check is needed.
        detector.detections = listOf(Detection(BoundingBox(100f, 50f, 400f, 750f), 0.9f))
        assertEquals(
            first.trackId,
            analyzer
                .analyze(changed(), request())
                .hidden
                .single()
                .trackId,
        )
    }

    @Test
    fun `after a scroll of unknown distance a missed person is not kept`() {
        analyzer.analyze(frame, request())
        detector.detections = emptyList()
        val result = analyzer.analyze(changed(), request(motion = FrameMotion.unknown(null)))
        assertTrue(result.hidden.isEmpty())
    }

    @Test
    fun `after a large scroll a missed person is not kept`() {
        analyzer.analyze(frame, request())
        detector.detections = emptyList()
        // A third of the 2400 px frame or more is large.
        val result = analyzer.analyze(changed(), request(motion = FrameMotion(0f, -820f)))
        assertTrue(result.hidden.isEmpty())
    }

    @Test
    fun `a scroll keeps the person's track and answer`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
        analyzer.analyze(frame, request())
        // The page moved 500 px: without the shift the boxes would not overlap at all.
        detector.detections = listOf(Detection(BoundingBox(100f, 700f, 400f, 1400f), 0.9f))
        val result = analyzer.analyze(changed(), request(motion = FrameMotion(0f, 500f)))
        assertTrue("seen twice, confidently not a woman: shown", result.hidden.isEmpty())
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `both genders or hide-all skip the classifier`() {
        analyzer.analyze(frame, request(target = GenderTarget.BOTH))
        analyzer.analyze(frame, request(hideAll = true))
        assertTrue(classifier.classified.isEmpty())
        assertEquals(1, analyzer.analyze(frame, request(hideAll = true)).hidden.size)
    }

    @Test
    fun `blur style carries a blur patch, cover style does not`() {
        assertNotNull(
            analyzer
                .analyze(frame, request(style = HideStyle.BLUR))
                .hidden
                .single()
                .blur,
        )
        assertNull(
            analyzer
                .analyze(frame, request(style = HideStyle.COVER))
                .hidden
                .single()
                .blur,
        )
    }

    @Test
    fun `held boxes keep their track, are never classified, and absorb detections inside them`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.99f) }
        val first = analyzer.analyze(frame, request()).hidden.single()
        val held = first.box
        // The person is under our patch; the detector only sees a sliver beside it.
        detector.detections = listOf(Detection(BoundingBox(120f, 220f, 380f, 880f), 0.5f))
        val second = analyzer.analyze(changed(), request(held = listOf(held))).hidden.single()
        assertEquals(first.trackId, second.trackId)
        assertTrue(second.held)
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `a person beside a held box is a new track`() {
        val held = BoundingBox(600f, 200f, 900f, 900f)
        val result = analyzer.analyze(frame, request(held = listOf(held)))
        assertEquals(2, result.hidden.size)
        assertFalse(result.hidden.first { it.box == person }.held)
        assertTrue(result.hidden.first { it.box == held }.held)
    }

    @Test
    fun `a new epoch drops old tracks`() {
        val first = analyzer.analyze(frame, request(epoch = 1)).hidden.single()
        val second = analyzer.analyze(frame, request(epoch = 2)).hidden.single()
        assertNotEquals(first.trackId, second.trackId)
    }

    @Test
    fun `finds an X glyph in the top-right corner`() {
        detector.detections = emptyList()
        val glyphFrame = PixelFrame().apply { reset(500, 1000) }
        glyphFrame.pixels.fill(0xFF_FF_FF_FF.toInt())

        fun dot(
            x: Int,
            y: Int,
        ) {
            for (dy in -2..2) for (dx in -2..2) glyphFrame.pixels[(y + dy) * 500 + x + dx] = 0xFF_00_00_00.toInt()
        }
        for (t in 0..400) {
            val d = 40 * t / 400
            dot(450 + d, 10 + d)
            dot(490 - d, 10 + d)
        }
        val result = analyzer.analyze(glyphFrame, request(glyph = true))
        assertEquals(BoundingBox(440f, 0f, 500f, 60f), result.closeGlyph)
        assertNull(analyzer.analyze(glyphFrame, request(glyph = false)).closeGlyph)
    }

    @Test
    fun `a blank frame has no glyph`() {
        detector.detections = emptyList()
        frame.pixels.fill(0xFF_20_20_20.toInt())
        assertNull(analyzer.analyze(frame, request(glyph = true)).closeGlyph)
    }
}

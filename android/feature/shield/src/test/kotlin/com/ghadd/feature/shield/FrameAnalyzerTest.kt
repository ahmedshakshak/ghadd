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
    ) = AnalysisRequest(target, hideAll, style, epoch, held, glyph)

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
        repeat(3) { assertEquals(1, analyzer.analyze(frame, request()).hidden.size) }
        assertEquals(3, classifier.classified.size)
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
        val second = analyzer.analyze(frame, request(held = listOf(held))).hidden.single()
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

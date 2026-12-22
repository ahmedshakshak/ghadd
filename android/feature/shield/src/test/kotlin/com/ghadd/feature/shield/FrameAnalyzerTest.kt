package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.HideRule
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
        threshold: Float = 0.70f,
        marks: Boolean = false,
    ) = AnalysisRequest(target, hideAll, style, epoch, held, glyph, motion, threshold, marks)

    private fun checkingRequest() = request().copy(safetyCheckFirst = false, record = true)

    /** The screen changed: one pixel differs, so the analyzer runs the models again. */
    private fun changed(): PixelFrame = frame.also { it.pixels[0] = it.pixels[0] + 1 }

    @Test
    fun `a sure non-target person is hidden on the first frame and shown after a second sure answer`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
        val first = analyzer.analyze(frame, request())
        assertEquals(listOf(person), first.hidden.map { it.box })
        assertEquals(1, first.people)
        assertEquals(listOf("1 MALE 95% body F0 M1@95"), first.answers)
        val second = analyzer.analyze(changed(), request())
        assertTrue(second.hidden.isEmpty())
        assertEquals(listOf("1 F0 M2@95"), second.shown)
        assertEquals(2, classifier.classified.size)
    }

    /** Decision 0059: with Hide people while scrolling off, a Sponsored post's people are checked inside its frame only. */
    @Test
    fun `with a region only people mostly inside it are classified and hidden`() {
        val inPost = BoundingBox(100f, 1300f, 400f, 1900f)
        val astride = BoundingBox(600f, 1100f, 900f, 1500f)
        detector.detections = listOf(Detection(person, 0.9f), Detection(inPost, 0.9f), Detection(astride, 0.9f))
        val post = BoundingBox(0f, 1200f, 1080f, 2200f)
        val analysis = analyzer.analyze(frame, request().copy(region = listOf(post), record = true))
        assertEquals(listOf(inPost, astride), analysis.hidden.map { it.box })
        assertEquals("the person above the post is not classified", listOf(inPost, astride), classifier.classified)
        assertEquals(2, analysis.tracks.size)
        // No region: everyone, as with the switch on.
        val all = analyzer.analyze(changed(), request())
        assertEquals(3, all.hidden.size)
    }

    /** 2026-12-21 tuning, rule 2: a weak box over most of the screen is tracked and marked; the controller decides its cover. */
    @Test
    fun `a giant weak box is tracked, classified and marked, a giant strong one is not marked`() {
        val giant = BoundingBox(7f, 129f, 1075f, 2246f)
        detector.detections = listOf(Detection(person, 0.9f), Detection(giant, 0.31f))
        val screen = BoundingBox(0f, 0f, 1080f, 2340f)
        val weak = analyzer.analyze(frame, request().copy(screen = screen))
        assertEquals(listOf(false, true), weak.hidden.map { it.giantWeak })
        assertEquals("its votes count", listOf(person, giant), classifier.classified)
        detector.detections = listOf(Detection(person, 0.9f), Detection(giant, 0.8f))
        val strong = analyzer.analyze(changed(), request().copy(screen = screen))
        assertTrue(strong.hidden.none { it.giantWeak })
    }

    @Test
    fun `an empty region checks nobody`() {
        val analysis = analyzer.analyze(frame, request().copy(region = emptyList()))
        assertTrue(analysis.hidden.isEmpty())
        assertTrue(classifier.classified.isEmpty())
    }

    /** Decision 0053, part 2: with Safety check first off, new people show while the shield checks them. */
    @Test
    fun `with safety check first off a new person shows while checked, and a target answer hides for good`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
        val first = analyzer.analyze(frame, checkingRequest())
        assertTrue(first.hidden.isEmpty())
        assertEquals(HideRule.CHECKING, first.tracks.single().rule)
        // A weak target answer does not cover, and the next capture asks again.
        classifier.answer = { GenderResult(Gender.FEMALE, 0.65f) }
        assertTrue(analyzer.analyze(changed(), checkingRequest()).hidden.isEmpty())
        classifier.answer = { GenderResult(Gender.FEMALE, 0.75f) }
        val target = analyzer.analyze(changed(), checkingRequest())
        assertEquals(HideRule.TARGET_VOTE, target.hidden.single().rule)
        classifier.answer = { GenderResult(Gender.MALE, 0.99f) }
        repeat(3) { assertEquals(1, analyzer.analyze(changed(), checkingRequest()).hidden.size) }
        assertEquals(3, classifier.classified.size)
    }

    /** Decision 0053, amended 2026-12-22: a risky moment covers people not decided yet, until decided. */
    @Test
    fun `in a risky moment a person not decided yet stays covered until decided, also after it`() {
        val outside = BoundingBox(100f, 1300f, 400f, 1900f)
        detector.detections = listOf(Detection(person, 0.9f), Detection(outside, 0.9f))
        classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
        val post = listOf(BoundingBox(0f, 0f, 1080f, 1200f))
        val moment = analyzer.analyze(frame, checkingRequest().copy(risky = post))
        assertEquals(listOf(person), moment.hidden.map { it.box })
        assertEquals(HideRule.NOT_SURE_YET, moment.hidden.single().rule)
        assertEquals("outside it, not sure shows", listOf(HideRule.CHECKING), moment.shownRules)
        val after = analyzer.analyze(changed(), checkingRequest())
        assertEquals("still covered after the moment", listOf(person), after.hidden.map { it.box })
        classifier.answer = { GenderResult(Gender.MALE, 0.95f) }
        analyzer.analyze(changed(), checkingRequest())
        assertTrue("two sure answers show him", analyzer.analyze(changed(), checkingRequest()).hidden.isEmpty())
        // Another app in front: nothing is remembered.
        classifier.answer = { GenderResult(Gender.MALE, 0.8f) }
        assertTrue(analyzer.analyze(changed(), checkingRequest().copy(epoch = 2)).hidden.isEmpty())
    }

    @Test
    fun `with safety check first off all people are still hidden at once`() {
        val all = analyzer.analyze(frame, checkingRequest().copy(target = GenderTarget.BOTH, hideAllPeople = true))
        assertEquals(HideRule.ALL_PEOPLE, all.hidden.single().rule)
        assertTrue(classifier.classified.isEmpty())
    }

    @Test
    fun `an unchanged frame gives no second vote`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.99f) }
        repeat(3) { assertEquals(1, analyzer.analyze(frame, request()).hidden.size) }
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `answers below the reveal threshold never reveal`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.91f) }
        repeat(5) { assertEquals(1, analyzer.analyze(changed(), request()).hidden.size) }
        assertEquals(5, classifier.classified.size)
    }

    @Test
    fun `a target person stays hidden and is classified once`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.7f) }
        repeat(3) { assertEquals(1, analyzer.analyze(changed(), request()).hidden.size) }
        assertEquals(1, classifier.classified.size)
    }

    @Test
    fun `one target answer hides for good, whatever comes after`() {
        val answers = ArrayDeque(listOf(GenderResult(Gender.FEMALE, 0.75f), GenderResult(Gender.MALE, 0.99f)))
        classifier.answer = { answers.removeFirstOrNull() ?: GenderResult(Gender.MALE, 0.99f) }
        repeat(4) { assertEquals(1, analyzer.analyze(changed(), request()).hidden.size) }
        assertEquals(1, classifier.classified.size)
    }

    /** Phone review 2026-12-16, item 4 (decision 0044): the user's sensitivity sets the sticky threshold. */
    @Test
    fun `a weak target answer hides for good only at a low threshold`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.6f) }
        assertEquals(1, analyzer.analyze(changed(), request(threshold = 0.5f)).hidden.size)
        classifier.answer = { GenderResult(Gender.MALE, 0.99f) }
        repeat(3) { assertEquals(1, analyzer.analyze(changed(), request(threshold = 0.5f)).hidden.size) }
        assertEquals(1, classifier.classified.size)
        // The user moves the slider to "hide less": the same answers no longer stick, so two sure answers reveal.
        assertEquals(1, analyzer.analyze(changed(), request(threshold = 0.7f)).hidden.size)
        assertTrue(analyzer.analyze(changed(), request(threshold = 0.7f)).hidden.isEmpty())
    }

    /** The portrait is hidden, missed until its track expires, then found again a little off as a new track. */
    private fun hideLoseAndFindAgain(firstAnswer: GenderResult): Pair<Int, Int> {
        classifier.answer = { firstAnswer }
        val first = analyzer.analyze(frame, request()).hidden.single()
        detector.detections = emptyList()
        repeat(3) { analyzer.analyze(changed(), request()) }
        detector.detections = listOf(Detection(BoundingBox(110f, 220f, 395f, 890f), 0.9f))
        classifier.answer = { GenderResult(Gender.MALE, 0.88f) }
        val again = analyzer.analyze(changed(), request()).hidden.single()
        assertNotEquals(first.trackId, again.trackId)
        return first.trackId to again.trackId
    }

    @Test
    fun `Marie Curie - found again as a new track with one MALE 0,88 answer - stays covered`() {
        val (_, again) = hideLoseAndFindAgain(GenderResult(Gender.MALE, 0.88f))
        assertEquals(2, classifier.classified.size)
        repeat(5) {
            assertEquals(
                again,
                analyzer
                    .analyze(changed(), request())
                    .hidden
                    .single()
                    .trackId,
            )
        }
    }

    @Test
    fun `Marie Curie - found again after a FEMALE answer - stays covered and is not asked again`() {
        val (_, again) = hideLoseAndFindAgain(GenderResult(Gender.FEMALE, 0.8f))
        classifier.answer = { GenderResult(Gender.MALE, 0.99f) }
        repeat(5) {
            assertEquals(
                again,
                analyzer
                    .analyze(changed(), request())
                    .hidden
                    .single()
                    .trackId,
            )
        }
        // The new track took over her FEMALE vote, so it is hidden for good.
        assertEquals(1, classifier.classified.size)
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
        assertTrue("the same track, two sure answers: shown", result.hidden.isEmpty())
        assertEquals(listOf("1 F0 M2@95"), result.shown)
        assertEquals(2, classifier.classified.size)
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
        assertEquals(BoundingBox(425.5f, 0f, 500f, 75.5f), result.closeGlyph)
        assertNull(analyzer.analyze(glyphFrame, request(glyph = false)).closeGlyph)
    }

    @Test
    fun `a blank frame has no glyph`() {
        detector.detections = emptyList()
        frame.pixels.fill(0xFF_20_20_20.toInt())
        assertNull(analyzer.analyze(frame, request(glyph = true)).closeGlyph)
    }

    /** Phone review 2026-12-16, item 2a (decision 0044): the developer view marks hidden and shown people. */
    @Test
    fun `the developer view marks every person with the answer, only when asked`() {
        classifier.answer = { GenderResult(Gender.MALE, 0.97f) }
        assertTrue(analyzer.analyze(frame, request()).marks.isEmpty())
        val first = analyzer.analyze(changed(), request(marks = true))
        assertEquals(listOf(DetectionMark(person, "M 0.97 body", shown = true)), first.marks)
        // Before any answer, and when all people are hidden without the classifier: "?".
        val all = FrameAnalyzer(detector, classifier).analyze(frame, request(target = GenderTarget.BOTH, marks = true))
        assertEquals(listOf(DetectionMark(person, "?", shown = false)), all.marks)
    }

    @Test
    fun `a hidden person is marked as hidden`() {
        classifier.answer = { GenderResult(Gender.FEMALE, 0.834f) }
        val result = analyzer.analyze(frame, request(marks = true))
        assertEquals(listOf(DetectionMark(person, "F 0.83 body", shown = false)), result.marks)
        assertEquals(1, result.hidden.size)
    }
}

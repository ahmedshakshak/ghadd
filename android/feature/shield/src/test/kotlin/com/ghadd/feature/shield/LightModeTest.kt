package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeFaceDetector
import com.ghadd.core.detection.fake.FakeFaceGenderClassifier
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.HideRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 0055: light mode for slow phones. Only the 2 biggest people on screen are checked, on the
 * face path alone. The rest are never checked; Cover the rest covers or shows them.
 */
class LightModeTest {
    // Areas: big 400,000, middle 180,000, small 60,000 screen px.
    private val big = BoundingBox(0f, 0f, 400f, 1000f)
    private val middle = BoundingBox(450f, 0f, 750f, 600f)
    private val small = BoundingBox(800f, 1000f, 1000f, 1300f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }

    /** The shipped values (models.json `faceGender.fusion`). */
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 24f, faceSure = 0.95f, bodySure = 0.9f)
    private val detector = FakePersonDetector(listOf(Detection(big, 0.9f), Detection(middle, 0.9f), Detection(small, 0.9f)))
    private val body = FakeGenderClassifier { GenderResult(Gender.MALE, 0.99f) }

    /** A usable face at the top of each person: 100 screen px, 50 frame px. */
    private val faces = FakeFaceDetector { FaceDetection(BoundingBox(it.left, it.top, it.left + 100f, it.top + 100f), 0.95f) }
    private val face = FakeFaceGenderClassifier { GenderResult(Gender.MALE, 0.97f) }
    private val analyzer = FrameAnalyzer(detector, FaceAwareGenderClassifier(body, faces, face, fusion))

    private fun request(
        light: Boolean = true,
        coverRest: Boolean = true,
        safetyCheckFirst: Boolean = true,
        target: GenderTarget = GenderTarget.WOMEN,
    ) = AnalysisRequest(
        target,
        hideAllPeople = target == GenderTarget.BOTH,
        style = HideStyle.COVER,
        epoch = 1,
        hideThreshold = 0.7f,
        record = true,
        safetyCheckFirst = safetyCheckFirst,
        light = light,
        coverRest = coverRest,
    )

    /** The screen changed: one pixel differs, so the analyzer runs the models again. */
    private fun changed(): PixelFrame = frame.also { it.pixels[0] = it.pixels[0] + 1 }

    private fun FrameAnalysis.rule(box: BoundingBox): HideRule = tracks.single { it.box == box }.rule

    private fun FrameAnalysis.hiddenBoxes(): Set<BoundingBox> = hidden.map { it.box }.toSet()

    @Test
    fun `only the two biggest people are checked, on faces only`() {
        val first = analyzer.analyze(frame, request())
        assertEquals("the face detector looks only at the 2 biggest", listOf(big, middle), faces.searched)
        assertEquals(2, face.classified.size)
        assertTrue("light mode never runs the body head", body.classified.isEmpty())
        assertTrue(
            first.tracks
                .single { it.box == big }
                .answer!!
                .bodySkipped,
        )
        assertNull(first.tracks.single { it.box == small }.answer)
        // One sure face vote each shows the two biggest (amended 2026-12-20). The rest is never checked.
        assertEquals(HideRule.ONE_SURE_FACE, first.rule(big))
        assertEquals(HideRule.ONE_SURE_FACE, first.rule(middle))
        assertEquals(HideRule.REST_COVERED, first.rule(small))
        assertEquals(setOf(small), first.hiddenBoxes())

        // They are checked again, so a later target answer could still hide them.
        val second = analyzer.analyze(changed(), request())
        assertEquals(HideRule.TWO_SURE_VOTES, second.rule(big))
        assertEquals(HideRule.TWO_SURE_VOTES, second.rule(middle))
        assertEquals(HideRule.REST_COVERED, second.rule(small))
        assertEquals(setOf(small), second.hiddenBoxes())
        assertEquals(listOf(big, middle, big, middle), faces.searched)
        assertTrue(body.classified.isEmpty())
    }

    @Test
    fun `with cover the rest off the rest show`() {
        val analysis = analyzer.analyze(frame, request(coverRest = false))
        assertEquals(HideRule.REST_SHOWN, analysis.rule(small))
        // The two biggest show too: one sure face answer each (amended 2026-12-20).
        assertEquals(emptySet<BoundingBox>(), analysis.hiddenBoxes())
        // Safety check first does not change the rest.
        val checking = analyzer.analyze(changed(), request(coverRest = false, safetyCheckFirst = false))
        assertEquals(HideRule.REST_SHOWN, checking.rule(small))
    }

    @Test
    fun `a person who grows into the two biggest is checked, and an earlier target vote still hides`() {
        face.answer = { if (it.left == middle.left) GenderResult(Gender.FEMALE, 0.9f) else GenderResult(Gender.MALE, 0.97f) }
        val first = analyzer.analyze(frame, request(coverRest = false))
        assertEquals(HideRule.TARGET_VOTE, first.rule(middle))
        assertEquals(HideRule.REST_SHOWN, first.rule(small))

        // A scroll: the small person comes close, the middle one goes far. Same tracks, new ranking.
        val shrunk = BoundingBox(450f, 0f, 650f, 300f)
        val grown = BoundingBox(800f, 1000f, 1050f, 1400f)
        detector.enqueue(listOf(Detection(big, 0.9f), Detection(shrunk, 0.9f), Detection(grown, 0.9f)))
        val second = analyzer.analyze(changed(), request(coverRest = false))
        assertEquals(listOf(1, 2, 3), second.tracks.map { it.id })
        assertEquals("the grown person is checked now", grown, faces.searched.last())
        assertEquals(HideRule.ONE_SURE_FACE, second.rule(grown))
        // The woman is in the rest now. Her target vote keeps her hidden for good.
        assertEquals(HideRule.TARGET_VOTE, second.rule(shrunk))
        assertEquals(setOf(shrunk), second.hiddenBoxes())
        assertTrue(body.classified.isEmpty())
    }

    @Test
    fun `no face gives no answer and no vote, and the next capture looks again`() {
        faces.answer = { null }
        val first = analyzer.analyze(frame, request(coverRest = false))
        assertTrue(face.classified.isEmpty())
        assertTrue(body.classified.isEmpty())
        assertEquals("F0 M0", first.tracks.single { it.box == big }.votes)
        assertEquals(
            GenderResult.UNKNOWN,
            first.tracks
                .single { it.box == big }
                .answer!!
                .result,
        )
        assertEquals(HideRule.NOT_SURE_YET, first.rule(big))
        // With Safety check first off, a person not checked yet shows.
        val checking = analyzer.analyze(changed(), request(coverRest = false, safetyCheckFirst = false))
        assertEquals(HideRule.CHECKING, checking.rule(big))
        assertEquals(4, faces.searched.size)
        // A face shows up later: it is checked then.
        faces.answer = { FaceDetection(BoundingBox(it.left, it.top, it.left + 100f, it.top + 100f), 0.95f) }
        val later = analyzer.analyze(changed(), request(coverRest = false))
        assertEquals("F0 M1@97", later.tracks.single { it.box == big }.votes)
        assertTrue(body.classified.isEmpty())
    }

    @Test
    fun `normal mode checks everyone, body and face, as before`() {
        val analysis = analyzer.analyze(frame, request(light = false))
        assertEquals(listOf(big, middle, small), faces.searched)
        assertEquals(listOf(big, middle, small), body.classified)
        // Face and body agree at 0.92 or more on a first capture: agreeing heads shows them.
        for (box in listOf(big, middle, small)) assertEquals(HideRule.AGREEING_HEADS, analysis.rule(box))
        assertTrue(analysis.hidden.isEmpty())
    }

    @Test
    fun `all people hide everyone with no check in light mode too`() {
        val analysis = analyzer.analyze(frame, request(target = GenderTarget.BOTH))
        assertTrue(faces.searched.isEmpty())
        for (box in listOf(big, middle, small)) assertEquals(HideRule.ALL_PEOPLE, analysis.rule(box))
    }
}

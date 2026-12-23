package com.ghadd.feature.shield

import com.ghadd.core.detection.BabyScore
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

/** Decision 0062: babies (0 to 2 years) are shown. Everybody older follows the rules for adults. */
class BabyTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)

    /** Near the top of the person box: their own face. */
    private val faceBox = BoundingBox(200f, 220f, 320f, 340f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 24f, faceSure = 0.95f, bodySure = 0.8f)
    private val yes = BabyScore(3f, 6f, isBaby = true)
    private val no = BabyScore(-5f, 2f, isBaby = false)

    private val body = FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.97f) }
    private val faces = FakeFaceDetector { FaceDetection(faceBox, 0.95f) }
    private val face = FakeFaceGenderClassifier(baby = { yes }) { GenderResult(Gender.FEMALE, 0.98f) }
    private val detector = FakePersonDetector(listOf(Detection(person, 0.9f)))
    private val analyzer = FrameAnalyzer(detector, FaceAwareGenderClassifier(body, faces, face, fusion))

    private fun analyze(
        target: GenderTarget = GenderTarget.WOMEN,
        light: Boolean = false,
    ): TrackLog {
        frame.pixels[0]++ // the screen changed, so the models run again
        val request =
            AnalysisRequest(target, hideAllPeople = false, style = HideStyle.COVER, epoch = 1, record = true, light = light)
        return analyzer.analyze(frame, request).tracks.single()
    }

    @Test
    fun `a baby girl is shown on her first capture, after three views`() {
        val track = analyze()
        assertEquals(HideRule.BABY, track.rule)
        assertEquals("three views, one classifier run each", 3, face.classified.size)
        assertEquals(person, faces.searched[0])
        assertEquals(BoundingBox(115f, 235f, 385f, 865f), faces.searched[1])
        assertEquals(BoundingBox(130f, 270f, 370f, 830f), faces.searched[2])
        assertEquals(true, track.answer!!.baby)
        assertEquals("the report keeps the first view's score", yes, track.answer!!.babyScore)
        assertEquals(GenderResult(Gender.FEMALE, 0.98f), track.answer!!.result)
    }

    @Test
    fun `a woman or a child from 3 years up is hidden, at no extra model run`() {
        face.baby = { no }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
        assertEquals(1, face.classified.size)
        analyze()
        assertEquals("hidden for good, not checked again", 1, face.classified.size)
    }

    @Test
    fun `one view that says no is enough to hide`() {
        for (failing in 2..3) {
            var view = 0
            face.baby = { if (++view == failing) no else yes }
            val fresh = FrameAnalyzer(detector, FaceAwareGenderClassifier(body, faces, face, fusion))
            frame.pixels[0]++
            val request = AnalysisRequest(GenderTarget.WOMEN, false, HideStyle.COVER, epoch = 1, record = true)
            assertEquals(
                "view $failing",
                HideRule.TARGET_VOTE,
                fresh
                    .analyze(frame, request)
                    .tracks
                    .single()
                    .rule,
            )
            assertEquals(failing, view)
        }
    }

    @Test
    fun `a face lost in a trimmed view is not a baby`() {
        faces.answer = { if (it == person) FaceDetection(faceBox, 0.95f) else null }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
    }

    @Test
    fun `a mother stays hidden when her box holds her face and the baby's`() {
        faces.answer = { FaceDetection(faceBox, 0.95f, alone = false) }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
    }

    @Test
    fun `a mother stays hidden when only the baby she holds has a face`() {
        // Her face is out of the picture; the baby's is at her chest: 180 px down, for a face of 120.
        faces.answer = { FaceDetection(BoundingBox(200f, 380f, 320f, 500f), 0.95f) }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
    }

    @Test
    fun `a later capture that says no hides for good`() {
        assertEquals(HideRule.BABY, analyze().rule)
        face.baby = { no }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
        face.baby = { yes }
        assertEquals(HideRule.TARGET_VOTE, analyze().rule)
    }

    @Test
    fun `a person who was not a baby once never becomes one`() {
        face.baby = { no }
        face.answer = { GenderResult(Gender.FEMALE, 0.55f) }
        body.answer = { GenderResult(Gender.FEMALE, 0.55f) }
        assertEquals(HideRule.NOT_SURE_YET, analyze().rule)
        face.baby = { yes }
        assertEquals(HideRule.NOT_SURE_YET, analyze().rule)
    }

    @Test
    fun `without a usable face there is no baby answer`() {
        faces.answer = { FaceDetection(BoundingBox(200f, 220f, 240f, 260f), 0.95f) }
        val track = analyze()
        assertEquals(HideRule.TARGET_VOTE, track.rule)
        assertNull(track.answer!!.baby)
    }

    @Test
    fun `target Men and light mode show babies too, All people does not`() {
        face.answer = { GenderResult(Gender.MALE, 0.98f) }
        assertEquals(HideRule.BABY, analyze(GenderTarget.MEN).rule)
        val light = FrameAnalyzer(detector, FaceAwareGenderClassifier(body, faces, face, fusion))
        val request = AnalysisRequest(GenderTarget.MEN, false, HideStyle.COVER, epoch = 1, record = true, light = true)
        assertEquals(
            HideRule.BABY,
            light
                .analyze(frame, request)
                .tracks
                .single()
                .rule,
        )
        val ran = face.classified.size
        assertEquals(HideRule.ALL_PEOPLE, analyze(GenderTarget.BOTH).rule)
        assertEquals(ran, face.classified.size)
    }

    @Test
    fun `a baby who left hides nobody who appears there next`() {
        assertEquals(HideRule.BABY, analyze().rule)
        detector.detections = emptyList()
        repeat(3) {
            frame.pixels[0]++
            analyzer.analyze(frame, AnalysisRequest(GenderTarget.WOMEN, false, HideStyle.COVER, epoch = 1))
        }
        detector.detections = listOf(Detection(person, 0.9f))
        val again = analyze()
        assertTrue(again.id > 1)
        assertEquals(HideRule.BABY, again.rule)
    }
}

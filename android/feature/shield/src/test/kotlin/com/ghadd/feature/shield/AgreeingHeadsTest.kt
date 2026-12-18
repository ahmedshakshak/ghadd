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
import com.ghadd.core.policy.Tracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0053: a sure face and a sure body for the other label show a new person after one capture. */
class AgreeingHeadsTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val faceBox = BoundingBox(200f, 220f, 300f, 320f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 16f, faceSure = 0.9f, bodySure = 0.8f)
    private val body = FakeGenderClassifier()
    private val faces = FakeFaceDetector { FaceDetection(faceBox, 0.95f) }
    private val face = FakeFaceGenderClassifier()
    private val classifier = FaceAwareGenderClassifier(body, faces, face, fusion)

    private fun analyzer(tracker: Tracker = Tracker()) =
        FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), classifier, tracker)

    private fun request(target: GenderTarget = GenderTarget.WOMEN) =
        AnalysisRequest(target, hideAllPeople = false, style = HideStyle.COVER, epoch = 1, hideThreshold = 0.6f, record = true)

    /** The screen changed: one pixel differs, so the analyzer runs the models again. */
    private fun changed(): PixelFrame = frame.also { it.pixels[0] = it.pixels[0] + 1 }

    private fun male(p: Float) = GenderResult(Gender.MALE, p)

    private fun female(p: Float) = GenderResult(Gender.FEMALE, p)

    /** The body and face answers from now on. */
    private fun answers(
        bodyAnswer: GenderResult,
        faceAnswer: GenderResult,
    ) {
        body.answer = { bodyAnswer }
        face.answer = { faceAnswer }
    }

    private val FrameAnalysis.rule: HideRule get() = tracks.single().rule

    @Test
    fun `a sure face and a sure body show a man after one capture`() {
        answers(male(0.95f), male(0.97f))
        val first = analyzer().analyze(frame, request())
        assertTrue(first.hidden.isEmpty())
        assertEquals(HideRule.AGREEING_HEADS, first.rule)
        assertEquals(listOf("1 F0 M1@97 both M@95"), first.shown)
        assertEquals(listOf("1 MALE 97% face F0 M1@97 both M@95"), first.answers)
    }

    /** One case: the body answer, the face found (null: none), and the face answer. */
    private data class Case(
        val body: GenderResult,
        val face: FaceDetection?,
        val faceAnswer: GenderResult,
    )

    @Test
    fun `one sure head is not enough`() {
        val tiny = FaceDetection(BoundingBox(200f, 220f, 220f, 240f), 0.95f)
        val cases =
            listOf(
                Case(male(0.97f), null, male(0.99f)), // body alone: no face
                Case(male(0.97f), tiny, male(0.99f)), // body alone: the face is too small to use
                Case(male(0.97f), FaceDetection(faceBox, 0.3f), male(0.99f)), // body alone: the face score is too low
                Case(male(0.85f), FaceDetection(faceBox, 0.95f), male(0.97f)), // face sure, body not
                Case(male(0.97f), FaceDetection(faceBox, 0.95f), male(0.91f)), // body sure, face not
                Case(female(0.6f), FaceDetection(faceBox, 0.95f), male(0.97f)), // face sure, body for the other label
            )
        for (case in cases) {
            faces.answer = { case.face }
            answers(case.body, case.faceAnswer)
            val first = analyzer().analyze(frame, request())
            assertEquals("$case", 1, first.hidden.size)
            assertEquals("$case", HideRule.NOT_SURE_YET, first.rule)
        }
    }

    @Test
    fun `a target answer after agreeing heads hides for good`() {
        answers(male(0.95f), male(0.97f))
        val analyzer = analyzer()
        assertTrue(analyzer.analyze(frame, request()).hidden.isEmpty())
        answers(female(0.7f), female(0.65f))
        val second = analyzer.analyze(changed(), request())
        assertEquals(1, second.hidden.size)
        assertEquals(HideRule.TARGET_VOTE, second.rule)
        answers(male(0.99f), male(0.99f))
        repeat(3) {
            val later = analyzer.analyze(changed(), request())
            assertEquals(1, later.hidden.size)
            assertEquals(HideRule.TARGET_VOTE, later.rule)
        }
        // A person hidden for good is not classified again.
        assertEquals(2, body.classified.size)
    }

    @Test
    fun `a provisional person is checked on each new capture until a second sure vote`() {
        answers(male(0.95f), male(0.97f))
        val analyzer = analyzer()
        analyzer.analyze(frame, request())
        // A weak answer neither hides nor settles: still shown, and checked again.
        answers(male(0.7f), male(0.8f))
        val weak = analyzer.analyze(changed(), request())
        assertTrue(weak.hidden.isEmpty())
        assertEquals(HideRule.AGREEING_HEADS, weak.rule)
        answers(male(0.93f), male(0.6f))
        val sure = analyzer.analyze(changed(), request())
        assertTrue(sure.hidden.isEmpty())
        assertEquals(HideRule.TWO_SURE_VOTES, sure.rule)
        assertEquals(3, body.classified.size)
        // Settled: the 0039 rules apply again, so a sure answer and the same box ask nothing more.
        analyzer.analyze(changed(), request())
        assertEquals(3, body.classified.size)
    }

    @Test
    fun `an identical frame is not a second vote`() {
        answers(male(0.95f), male(0.97f))
        val analyzer = analyzer()
        repeat(3) {
            val same = analyzer.analyze(frame, request())
            assertTrue(same.hidden.isEmpty())
            assertEquals(HideRule.AGREEING_HEADS, same.rule)
        }
        assertEquals(1, body.classified.size)
    }

    @Test
    fun `only the first capture can reveal on agreeing heads`() {
        answers(male(0.7f), male(0.8f))
        val analyzer = analyzer()
        assertEquals(HideRule.NOT_SURE_YET, analyzer.analyze(frame, request()).rule)
        answers(male(0.95f), male(0.97f))
        val second = analyzer.analyze(changed(), request())
        assertEquals(1, second.hidden.size)
        assertEquals(HideRule.NOT_SURE_YET, second.rule)
        assertEquals(HideRule.TWO_SURE_VOTES, analyzer.analyze(changed(), request()).rule)
    }

    @Test
    fun `with the switch off a person needs two sure votes as before`() {
        answers(male(0.95f), male(0.97f))
        val analyzer = analyzer(Tracker(agreeingHeads = false))
        val first = analyzer.analyze(frame, request())
        assertEquals(1, first.hidden.size)
        assertEquals(HideRule.NOT_SURE_YET, first.rule)
        assertEquals(listOf("1 MALE 97% face F0 M1@97"), first.answers)
        val second = analyzer.analyze(changed(), request())
        assertTrue(second.hidden.isEmpty())
        assertEquals(HideRule.TWO_SURE_VOTES, second.rule)
    }

    @Test
    fun `target Men is the mirror image`() {
        answers(female(0.94f), female(0.96f))
        val men = analyzer().analyze(frame, request(GenderTarget.MEN))
        assertTrue(men.hidden.isEmpty())
        assertEquals(HideRule.AGREEING_HEADS, men.rule)
        // The same answers with target Women are a target vote.
        val women = analyzer().analyze(frame, request(GenderTarget.WOMEN))
        assertEquals(1, women.hidden.size)
        assertEquals(HideRule.TARGET_VOTE, women.rule)
        // Target Men: a man after agreeing heads for a woman hides for good.
        val analyzer = analyzer()
        analyzer.analyze(frame, request(GenderTarget.MEN))
        answers(male(0.65f), male(0.62f))
        assertEquals(HideRule.TARGET_VOTE, analyzer.analyze(changed(), request(GenderTarget.MEN)).rule)
    }

    @Test
    fun `all people hides a person with agreeing heads`() {
        answers(male(0.95f), male(0.97f))
        val all = analyzer().analyze(frame, request(GenderTarget.BOTH))
        assertEquals(1, all.hidden.size)
        assertEquals(HideRule.ALL_PEOPLE, all.rule)
    }
}

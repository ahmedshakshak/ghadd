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
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.Votes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The face path in the shield (decision 0043): fused answers, their source, and the body-only fallback. */
class FacePathTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val faceBox = BoundingBox(200f, 220f, 300f, 320f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 16f, faceSure = 0.9f, bodySure = 0.8f)

    private fun answer(pFemale: Float?): GenderResult =
        when {
            pFemale == null -> GenderResult.UNKNOWN
            pFemale >= 0.5f -> GenderResult(Gender.FEMALE, pFemale)
            else -> GenderResult(Gender.MALE, 1f - pFemale)
        }

    private fun request(marks: Boolean = true) = AnalysisRequest(GenderTarget.WOMEN, false, HideStyle.COVER, 1, marks = marks)

    /** One case of `test_combine` in `ml/tests/test_faces.py`: P(female) of body and face, the fused P(female) and its source. */
    private data class Case(
        val body: Float?,
        val face: Float?,
        val expected: Float?,
        val source: AnswerSource,
    )

    @Test
    fun `the shield follows the fusion rule of the Python reference`() {
        val cases =
            listOf(
                Case(0.7f, null, 0.7f, AnswerSource.BODY), // no usable face: body
                Case(0.7f, 0.95f, 0.95f, AnswerSource.FACE), // both female: the surer one
                Case(0.3f, 0.05f, 0.05f, AnswerSource.FACE), // both male: the surer one
                Case(0.97f, 0.6f, 0.97f, AnswerSource.BODY), // both female, the body surer
                Case(0.7f, 0.05f, 0.05f, AnswerSource.FACE), // sure face male, weak body female: face
                Case(0.3f, 0.97f, 0.97f, AnswerSource.FACE), // sure face female, weak body male: face
                Case(0.85f, 0.05f, null, AnswerSource.CONFLICT), // sure face male, strong body female: no answer
                Case(0.6f, 0.3f, null, AnswerSource.CONFLICT), // unsure face disagrees: no answer
                Case(null, 0.95f, 0.95f, AnswerSource.FACE), // no body answer: a sure face
                Case(null, 0.85f, null, AnswerSource.BODY), // no body answer, unsure face: no answer
                Case(null, null, null, AnswerSource.BODY),
            )
        for (case in cases) {
            val faces = FakeFaceDetector { if (case.face == null) null else FaceDetection(faceBox, 0.9f) }
            val classifier =
                FaceAwareGenderClassifier(
                    FakeGenderClassifier { answer(case.body) },
                    faces,
                    FakeFaceGenderClassifier { answer(case.face) },
                    fusion,
                )
            val analysis = FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), classifier).analyze(frame, request())
            val expected = answer(case.expected)
            val label = DetectionLabel.text(expected.gender, expected.confidence, case.source)
            assertEquals("$case", listOf(DetectionMark(person, label, shown = false)), analysis.marks)
            assertTrue("$case: the answer names its source", analysis.answers.single().contains(" ${case.source.label} "))
            // No case has a sure face and a sure body for the man label, so one capture does not reveal (decision 0053).
            assertEquals("$case", 1, analysis.hidden.size)
        }
    }

    @Test
    fun `a face answer for the other label never reveals against a strong body target answer`() {
        val classifier =
            FaceAwareGenderClassifier(
                FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.85f) },
                FakeFaceDetector { FaceDetection(faceBox, 0.95f) },
                FakeFaceGenderClassifier { GenderResult(Gender.MALE, 0.99f) },
                fusion,
            )
        val analyzer = FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), classifier)
        repeat(4) {
            val analysis = analyzer.analyze(frame.also { it.pixels[0] = it.pixels[0] + 1 }, request())
            assertEquals(1, analysis.hidden.size)
            assertTrue(analysis.shown.isEmpty())
            assertEquals("1 UNKNOWN 0% conflict ${Votes.NONE}", analysis.answers.single())
        }
    }

    @Test
    fun `two sure face answers reveal a man whose body answer is weak`() {
        val classifier =
            FaceAwareGenderClassifier(
                FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.6f) },
                FakeFaceDetector { FaceDetection(faceBox, 0.95f) },
                FakeFaceGenderClassifier { GenderResult(Gender.MALE, 0.97f) },
                fusion,
            )
        val analyzer = FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), classifier)
        assertEquals(1, analyzer.analyze(frame, request()).hidden.size)
        val second = analyzer.analyze(frame.also { it.pixels[0] = it.pixels[0] + 1 }, request())
        assertTrue(second.hidden.isEmpty())
        assertEquals(listOf(DetectionMark(person, "M 0.97 face", shown = true)), second.marks)
    }

    @Test
    fun `without face sections the body classifier answers alone`() {
        // DetectionModels.personGender is the body classifier when models.json has no face path.
        val body = FakeGenderClassifier { GenderResult(Gender.MALE, 0.97f) }
        val analysis = FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), body).analyze(frame, request())
        assertEquals(listOf(DetectionMark(person, "M 0.97 body", shown = false)), analysis.marks)
        assertEquals(listOf("1 MALE 97% body F0 M1@97"), analysis.answers)
        assertEquals(
            "detector cpu, classifier gpu, face path off",
            ShieldModels.backend("cpu", "gpu", faceDetector = null, faceHead = null, sharedEncoder = false),
        )
        assertEquals(
            "detector cpu, classifier cpu, face detector cpu, face head on the shared encoder",
            ShieldModels.backend("cpu", "cpu", "cpu", "cpu", sharedEncoder = true),
        )
    }

    /** Decision 0039, amended 2026-12-21: the usable face limits the cover, so it stays with its person. */
    @Test
    fun `a hidden person carries the last usable face, which moves with the box`() {
        val detector = FakePersonDetector(listOf(Detection(person, 0.9f)))
        val faces = FakeFaceDetector { FaceDetection(faceBox, 0.95f) }
        val classifier =
            FaceAwareGenderClassifier(
                FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.6f) },
                faces,
                FakeFaceGenderClassifier { GenderResult(Gender.FEMALE, 0.97f) },
                fusion,
            )
        val analyzer = FrameAnalyzer(detector, classifier)
        assertEquals(
            faceBox,
            analyzer
                .analyze(frame, request())
                .hidden
                .single()
                .face,
        )

        // Hidden for good: not classified again. The face keeps its place in the moved box.
        detector.detections = listOf(Detection(OverlayLayout.shifted(person, 0f, 40f), 0.9f))
        val moved = analyzer.analyze(frame.also { it.pixels[0] = it.pixels[0] + 1 }, request())
        assertEquals(1, faces.searched.size)
        assertEquals(OverlayLayout.shifted(faceBox, 0f, 40f), moved.hidden.single().face)
    }

    @Test
    fun `a face too small to use limits nothing`() {
        val tiny = BoundingBox(240f, 230f, 260f, 250f)
        val classifier =
            FaceAwareGenderClassifier(
                FakeGenderClassifier { GenderResult(Gender.FEMALE, 0.9f) },
                FakeFaceDetector { FaceDetection(tiny, 0.95f) },
                FakeFaceGenderClassifier { GenderResult(Gender.FEMALE, 0.97f) },
                fusion,
            )
        val analysis = FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), classifier).analyze(frame, request())
        assertEquals(1, analysis.hidden.size)
        assertEquals(null, analysis.hidden.single().face)
    }
}

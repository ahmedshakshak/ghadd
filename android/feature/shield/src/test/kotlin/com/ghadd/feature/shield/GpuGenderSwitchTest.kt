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
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.GpuGenderSkip
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.HideRule
import com.ghadd.feature.shield.report.ChipIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decision 0057: the analyzer switches to the gender model for the graphics chip while people are
 * tracked. They keep their votes, the new heads and fusion values answer from then on, and the
 * closed default classifier is never used again.
 */
class GpuGenderSwitchTest {
    private val man = BoundingBox(0f, 0f, 400f, 1000f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
    private val detector = FakePersonDetector(listOf(Detection(man, 0.9f)))

    /** A face 40 frame pixels wide: usable for the default pair (24 px), too small for the GPU pair (48 px). */
    private val faces = FakeFaceDetector { FaceDetection(BoundingBox(it.left, it.top, it.left + 80f, it.top + 80f), 0.95f) }

    private val defaultFusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 24f, faceSure = 0.95f, bodySure = 0.9f)
    private val defaultBody = FakeGenderClassifier { GenderResult.UNKNOWN }
    private val defaultFace = FakeFaceGenderClassifier { GenderResult(Gender.MALE, 0.97f) }

    private val gpuFusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 48f, faceSure = 0.95f, bodySure = 0.9f)
    private val gpuBody = FakeGenderClassifier { GenderResult(Gender.MALE, 0.96f) }
    private val gpuFace = FakeFaceGenderClassifier { GenderResult(Gender.FEMALE, 0.99f) }

    private val analyzer = FrameAnalyzer(detector, FaceAwareGenderClassifier(defaultBody, faces, defaultFace, defaultFusion))

    private fun request(light: Boolean = false) =
        AnalysisRequest(GenderTarget.WOMEN, hideAllPeople = false, style = HideStyle.COVER, epoch = 1, record = true, light = light)

    /** The screen changed: one pixel differs, so the analyzer runs the models again. */
    private fun changed(): PixelFrame = frame.also { it.pixels[0] = it.pixels[0] + 1 }

    /** What `DetectionModels.useGpuGender` does on the inference thread, between two captures. */
    private fun switchToGpu() {
        analyzer.useClassifier(FaceAwareGenderClassifier(gpuBody, faces, gpuFace, gpuFusion))
        // After the switch the default gender runner is closed. A fake that is closed throws when used.
        defaultBody.close()
        defaultFace.close()
    }

    @Test
    fun `a tracked person keeps their vote across the switch`() {
        // The default pair: one sure male vote from the face. Not enough to show him yet.
        val first = analyzer.analyze(frame, request()).tracks.single()
        assertEquals("F0 M1@97", first.votes)
        assertEquals(AnswerSource.FACE, first.source)
        assertEquals(HideRule.NOT_SURE_YET, first.rule)

        switchToGpu()

        // The GPU pair gives the second sure vote. The same track, so the two votes add up.
        val second = analyzer.analyze(changed(), request()).tracks.single()
        assertEquals("the same track", first.id, second.id)
        assertEquals("F0 M2@97", second.votes)
        assertEquals(HideRule.TWO_SURE_VOTES, second.rule)
        // The GPU fusion values decide: a 40 px face is too small there, so the body answers.
        assertEquals(AnswerSource.BODY, second.source)
        assertEquals(0.96f, second.answer!!.result.confidence, 1e-6f)
        assertTrue("the GPU face head never saw the small face", gpuFace.classified.isEmpty())
        assertEquals(1, gpuBody.classified.size)
        // The default pair ran once, before the switch.
        assertEquals(1, defaultFace.classified.size)
        assertEquals(1, defaultBody.classified.size)
    }

    @Test
    fun `a person hidden for good stays hidden after the switch`() {
        defaultFace.answer = { GenderResult(Gender.FEMALE, 0.97f) }
        assertEquals(
            HideRule.TARGET_VOTE,
            analyzer
                .analyze(frame, request())
                .tracks
                .single()
                .rule,
        )
        switchToGpu()
        val after = analyzer.analyze(changed(), request())
        assertEquals(HideRule.TARGET_VOTE, after.tracks.single().rule)
        assertEquals(1, after.hidden.size)
        assertTrue("a target vote needs no more answers", gpuBody.classified.isEmpty())
    }

    @Test
    fun `light mode uses the gpu face head and fusion values after the switch`() {
        // A bigger face: 60 frame pixels, usable for both pairs.
        faces.answer = { FaceDetection(BoundingBox(it.left, it.top, it.left + 120f, it.top + 120f), 0.95f) }
        analyzer.analyze(frame, request(light = true))
        assertEquals(1, defaultFace.classified.size)
        switchToGpu()
        val after = analyzer.analyze(changed(), request(light = true)).tracks.single()
        assertEquals(1, gpuFace.classified.size)
        assertTrue("light mode never runs a body head", gpuBody.classified.isEmpty())
        // The GPU face head says female 0.99: a target vote that hides for good.
        assertEquals(HideRule.TARGET_VOTE, after.rule)
        assertEquals("F1@99 M1@97", after.votes)
    }

    @Test
    fun `one log line per attempt says what the graphics chip did`() {
        val m31 = ChipIdentity("Samsung", "Exynos 9611", "exynos9611")
        val used =
            GenderModelStatus(
                gpu = true,
                compileMillis = 13_900,
                cacheHit = false,
                cacheSaved = true,
                runMillis = 233,
                defaultMillis = 1217,
            )
        assertEquals(
            "gender gpu variant: compile 13900 ms (cache miss), run 233 ms, default 1217 ms, using gpu",
            ShieldModels.gpuGenderLine(used.copy(backend = "automatic"), m31),
        )
        assertEquals(
            "gender gpu variant: compile 640 ms (cache hit), run 233 ms, default 1217 ms, using gpu",
            ShieldModels.gpuGenderLine(used.copy(compileMillis = 640, cacheHit = true), m31),
        )
        assertEquals(
            "gender gpu variant: compile 13900 ms (cache miss, not saved), run 2040 ms, default 1217 ms, using default (not faster)",
            ShieldModels.gpuGenderLine(used.copy(gpu = false, skip = GpuGenderSkip.NOT_FASTER, runMillis = 2040, cacheSaved = false), m31),
        )
        assertEquals(
            "gender gpu variant: default 39 ms, using default (fast phone)",
            ShieldModels.gpuGenderLine(GenderModelStatus(skip = GpuGenderSkip.FAST_PHONE, defaultMillis = 39), m31),
        )
        assertEquals(
            "gender gpu variant: default 1217 ms, using default (no file): models.json has no gpu section",
            ShieldModels.gpuGenderLine(
                GenderModelStatus(skip = GpuGenderSkip.NO_FILE, detail = "models.json has no gpu section", defaultMillis = 1217),
                m31,
            ),
        )
        assertEquals(
            "gender gpu variant: default 1217 ms, using default (crash guard): " +
                "the last attempt for this file and app version did not end; chip soc Samsung Exynos 9611, hardware exynos9611",
            ShieldModels.gpuGenderLine(
                GenderModelStatus(
                    skip = GpuGenderSkip.CRASH_GUARD,
                    detail = "the last attempt for this file and app version did not end",
                    defaultMillis = 1217,
                ),
                m31,
            ),
        )
        // A failed compile names the error, the chip and the backend, to fix that chip later.
        val failed =
            GenderModelStatus(
                skip = GpuGenderSkip.COMPILE_FAILED,
                detail = "LiteRtException: Failed to compile model",
                defaultMillis = 1217,
                backend = "automatic",
            )
        assertEquals(
            "gender gpu variant: default 1217 ms, using default (compile failed): LiteRtException: Failed to compile model; " +
                "chip soc Samsung Exynos 9611, hardware exynos9611, backend automatic",
            ShieldModels.gpuGenderLine(failed, m31),
        )
        // Android 11 has no chip names.
        val old = ShieldModels.gpuGenderLine(failed, ChipIdentity(null, null, "qcom"))
        assertTrue(old, old.endsWith("; chip hardware qcom, backend automatic"))
    }
}

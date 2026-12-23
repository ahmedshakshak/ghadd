package com.ghadd.feature.shield.report

import com.ghadd.core.detection.BabyScore
import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.RiskAssessment
import com.ghadd.core.policy.RiskReason
import com.ghadd.core.policy.SpecialCase
import com.ghadd.feature.shield.AnalysisTimes
import com.ghadd.feature.shield.AnswerLog
import com.ghadd.feature.shield.FrameAnalysis
import com.ghadd.feature.shield.ShroudReason
import com.ghadd.feature.shield.TrackLog
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0046: the log line of one capture. */
class CaptureLogTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val face = FaceDetection(BoundingBox(200f, 220f, 300f, 320f), 0.97f)

    private fun entry(
        answer: AnswerLog?,
        shroudAtCapture: ShroudReason? = null,
        shroud: ShroudReason? = null,
        rule: HideRule = HideRule.TARGET_VOTE,
        lightMode: Boolean = false,
        coverRest: Boolean = true,
        genderModelMillis: Long? = null,
        gpuGenderModel: Boolean = false,
        specialCase: SpecialCase? = null,
    ): CaptureEntry {
        val track =
            TrackLog(
                id = 3,
                box = person,
                held = false,
                confirmed = true,
                framesSeen = 2,
                gender = Gender.FEMALE,
                confidence = 0.93f,
                source = AnswerSource.FACE,
                votes = "F1@93 M0",
                rule = rule,
                answer = answer,
            )
        val analysis =
            FrameAnalysis(
                hidden = emptyList(),
                people = 1,
                glyphs = null,
                times = AnalysisTimes(2_000_000L, 30_000_000L, longArrayOf(45_500_000L)),
                detected = 1,
                detections = listOf(Detection(person, 0.91f)),
                tracks = listOf(track),
            )
        return CaptureEntry(
            packageName = "com.android.chrome",
            screen = BoundingBox(0f, 0f, 1080f, 2400f),
            frameWidth = 461,
            frameHeight = 1024,
            screenScale = 2.34f,
            includesOverlay = false,
            windowCapture = true,
            target = GenderTarget.WOMEN,
            hideAllPeople = false,
            sensitivity = 0.7f,
            mode = ShieldMode.SMART_STRICT,
            analysis = analysis,
            risk = RiskAssessment(RiskLevel.NORMAL, RiskReason.NONE, null),
            shroudAtCapture = shroudAtCapture,
            shroud = shroud,
            heldBoxes = 0,
            motion = "none",
            captureToResultMillis = 120,
            lightMode = lightMode,
            coverRest = coverRest,
            genderModelMillis = genderModelMillis,
            gpuGenderModel = gpuGenderModel,
            specialCase = specialCase,
        )
    }

    private val faceAnswer =
        AnswerLog(
            result = GenderResult(Gender.FEMALE, 0.93f),
            source = AnswerSource.FACE,
            body = GenderResult(Gender.FEMALE, 0.71f),
            face = face,
            faceGender = GenderResult(Gender.FEMALE, 0.93f),
            nanos = 45_500_000L,
        )

    @Test
    fun `the log line names the app, each person's answer with its source, the face, the rule and the timings`() {
        val json = CaptureLog.json(entry(faceAnswer), timeMillis = 1_800_000_000_000L, backend = "detector cpu, classifier cpu")
        assertEquals("com.android.chrome", json.text("app"))
        assertEquals("2027-01-15T08:00:00Z", json.text("time"))
        assertEquals("WOMEN", json.obj("settings").text("target"))
        assertEquals(0.7, json.obj("settings")["sensitivity"]!!.jsonPrimitive.double, 1e-6)
        assertTrue(json.obj("settings")["safetyCheckFirst"]!!.jsonPrimitive.boolean)
        assertEquals("NORMAL", json.obj("risk").text("level"))
        assertEquals("NONE", json.obj("risk").text("reason"))
        assertEquals("detector cpu, classifier cpu", json.text("backend"))
        assertEquals(1, json["detections"]!!.jsonArray.size)
        val p = json["people"]!!.jsonArray.single().jsonObject
        assertEquals("HIDE", p.text("decision"))
        assertEquals("TARGET_VOTE", p.text("rule"))
        assertFalse(p["provisional"]!!.jsonPrimitive.boolean)
        assertEquals("F1@93 M0", p.text("votes"))
        val answer = p.obj("answer")
        assertEquals("face", answer.text("source"))
        assertTrue(answer["facePath"]!!.jsonPrimitive.boolean)
        assertEquals("FEMALE", answer.obj("body").text("gender"))
        assertTrue(answer.obj("face")["found"]!!.jsonPrimitive.boolean)
        assertTrue(answer.obj("face")["usable"]!!.jsonPrimitive.boolean)
        assertEquals(0.97, answer.obj("face")["score"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(
            45.5,
            json
                .obj("times")["classifierMs"]!!
                .jsonArray
                .single()
                .jsonPrimitive.double,
            1e-6,
        )
        assertEquals(120.0, json.obj("times")["captureToResultMs"]!!.jsonPrimitive.double, 1e-6)
    }

    @Test
    fun `without a face the log says so, and a person not classified now has no answer`() {
        val noFace = faceAnswer.copyWithoutFace()
        val p =
            CaptureLog
                .json(entry(noFace), 0L, "x")["people"]!!
                .jsonArray
                .single()
                .jsonObject
        assertFalse(
            p
                .obj("answer")
                .obj("face")["found"]!!
                .jsonPrimitive.boolean,
        )
        assertFalse(
            p
                .obj("answer")
                .obj("face")["usable"]!!
                .jsonPrimitive.boolean,
        )
        val later =
            CaptureLog
                .json(entry(null), 0L, "x")["people"]!!
                .jsonArray
                .single()
                .jsonObject
        assertFalse(later["classifiedNow"]!!.jsonPrimitive.boolean)
        assertEquals("face", later.obj("lastAnswer").text("source"))
    }

    @Test
    fun `the logcat line sums up each person`() {
        val line = CaptureLog.summary(entry(faceAnswer))
        assertEquals(
            "capture com.android.chrome detected 1 people 1: #3 HIDE TARGET_VOTE now F 0.93 face (body F 0.71, face F 0.93) " +
                "votes F1@93 M0 | risk NORMAL NONE shroud none | 120 ms",
            line,
        )
    }

    /** Decision 0043, amended: a sure face answer for the target stopped early, so the body head did not run. */
    @Test
    fun `a skipped body head is logged`() {
        val skipped =
            AnswerLog(
                result = GenderResult(Gender.FEMALE, 0.97f),
                source = AnswerSource.FACE,
                body = null,
                face = face,
                faceGender = GenderResult(Gender.FEMALE, 0.97f),
                nanos = 20_000_000L,
                bodySkipped = true,
            )
        val answer =
            CaptureLog
                .json(entry(skipped), 0L, "x")["people"]!!
                .jsonArray
                .single()
                .jsonObject
                .obj("answer")
        assertTrue(answer["bodySkipped"]!!.jsonPrimitive.boolean)
        assertTrue(answer["facePath"]!!.jsonPrimitive.boolean)
        assertFalse(answer.containsKey("body"))
        assertTrue(CaptureLog.summary(entry(skipped)).contains("now F 0.97 face (body skipped, face F 0.97)"))
        val ran =
            CaptureLog
                .json(entry(faceAnswer), 0L, "x")["people"]!!
                .jsonArray
                .single()
                .jsonObject
                .obj("answer")
        assertFalse(ran["bodySkipped"]!!.jsonPrimitive.boolean)
    }

    /** Decision 0053: a person shown on agreeing heads is provisional, and the log says so. */
    @Test
    fun `a person shown on agreeing heads is logged as provisional`() {
        val agreed = entry(faceAnswer, rule = HideRule.AGREEING_HEADS)
        val p =
            CaptureLog
                .json(agreed, 0L, "x")["people"]!!
                .jsonArray
                .single()
                .jsonObject
        assertEquals("SHOW", p.text("decision"))
        assertEquals("AGREEING_HEADS", p.text("rule"))
        assertTrue(p["provisional"]!!.jsonPrimitive.boolean)
        assertTrue(CaptureLog.summary(agreed).contains("#3 SHOW AGREEING_HEADS now"))
    }

    /** Decision 0057: each capture says which gender model ran, the default one or the one for the graphics chip. */
    @Test
    fun `the gender model in use is logged`() {
        val default = CaptureLog.json(entry(faceAnswer, genderModelMillis = 1217L), 0L, "x")
        assertEquals("default", default.text("genderModel"))
        assertFalse(CaptureLog.summary(entry(faceAnswer)).contains("gender-gpu"))
        val gpu = entry(null, rule = HideRule.REST_SHOWN, lightMode = true, genderModelMillis = 233L, gpuGenderModel = true)
        val json = CaptureLog.json(gpu, 0L, "x")
        assertEquals("gpu", json.text("genderModel"))
        assertEquals("233", json.text("genderModelMs"))
        val line = CaptureLog.summary(gpu)
        assertTrue(line, line.startsWith("capture com.android.chrome detected 1 people 1 light gender-gpu: #3"))
    }

    /** Decision 0055: light mode, Cover the rest and the measured gender-model time are logged; so is the rest rule. */
    @Test
    fun `light mode and a person in the rest are logged`() {
        val light = entry(null, rule = HideRule.REST_SHOWN, lightMode = true, coverRest = false, genderModelMillis = 1614L)
        val json = CaptureLog.json(light, 0L, "x")
        assertTrue(json.obj("settings")["lightMode"]!!.jsonPrimitive.boolean)
        assertFalse(json.obj("settings")["coverRest"]!!.jsonPrimitive.boolean)
        assertEquals("1614", json.text("genderModelMs"))
        val p = json["people"]!!.jsonArray.single().jsonObject
        assertEquals("SHOW", p.text("decision"))
        assertEquals("REST_SHOWN", p.text("rule"))
        assertFalse(p["classifiedNow"]!!.jsonPrimitive.boolean)
        val line = CaptureLog.summary(light)
        assertTrue(line, line.startsWith("capture com.android.chrome detected 1 people 1 light: #3 SHOW REST_SHOWN votes F1@93 M0"))
        val covered = CaptureLog.summary(entry(null, rule = HideRule.REST_COVERED, lightMode = true))
        assertTrue(covered, covered.contains("#3 HIDE REST_COVERED votes"))
        // Normal mode: no light mark, and the settings say so.
        val normal = CaptureLog.json(entry(faceAnswer), 0L, "x")
        assertFalse(normal.obj("settings")["lightMode"]!!.jsonPrimitive.boolean)
        assertFalse(CaptureLog.summary(entry(faceAnswer)).contains(" light"))
    }

    /** Decision 0059: a capture a special case started with Hide people while scrolling off. */
    @Test
    fun `a special case capture with the switch off is logged`() {
        val special = entry(faceAnswer, specialCase = SpecialCase.SHORT_VIDEO)
        assertEquals("short_video", CaptureLog.json(special, 0L, "x").text("specialCase"))
        assertTrue(CaptureLog.summary(special).contains(" people_off short_video"))
        val on = entry(faceAnswer)
        assertTrue(CaptureLog.json(on, 0L, "x")["specialCase"] is JsonNull)
        assertFalse(CaptureLog.summary(on).contains("people_off"))
    }

    /** Item 15a: the line showed only the shroud after the check, which hid that the ad was revealed by it. */
    @Test
    fun `the logcat line shows the shroud before and after the check when it changed`() {
        val revealed = CaptureLog.summary(entry(null, shroudAtCapture = ShroudReason.AD, shroud = null))
        assertTrue(revealed, revealed.contains("shroud AD -> none |"))
        val kept = CaptureLog.summary(entry(null, shroudAtCapture = ShroudReason.AD, shroud = ShroudReason.AD))
        assertTrue(kept, kept.contains("shroud AD |"))
        val json = CaptureLog.json(entry(null, shroudAtCapture = ShroudReason.COVER_FIRST, shroud = null), 0L, "x")
        assertEquals("COVER_FIRST", json.text("shroudAtCapture"))
    }

    @Test
    fun `the line counts covers that follow views and veils, only when there are some`() {
        val base = entry(null)
        assertFalse(CaptureLog.summary(base).contains("anchored"))
        val scrolling =
            CaptureEntry(
                base.packageName,
                base.screen,
                base.frameWidth,
                base.frameHeight,
                base.screenScale,
                base.includesOverlay,
                base.windowCapture,
                base.target,
                base.hideAllPeople,
                base.sensitivity,
                base.mode,
                base.analysis,
                base.risk,
                base.shroudAtCapture,
                base.shroud,
                base.heldBoxes,
                base.motion,
                base.captureToResultMillis,
                anchoredCovers = 2,
                veils = 1,
            )
        assertTrue(CaptureLog.summary(scrolling).contains("| anchored 2 veils 1 |"))
        assertEquals("2", CaptureLog.json(scrolling, 0L, "x").text("anchoredCovers"))
    }

    @Test
    fun `a thumbnail keeps the frame's shape and maps screen boxes`() {
        val frame = PixelFrame().apply { reset(1000, 2000, screenLeft = 0f, screenTop = 100f, screenScale = 2f) }
        frame.pixels[1996 * 1000 + 996] = 0x123456
        val thumb = DebugThumbnail.of(frame, IntArray(0), maxSide = 512)
        assertEquals(256, thumb.width)
        assertEquals(512, thumb.height)
        assertEquals(0x123456, thumb.pixels[511 * 256 + 255])
        // Screen x 2000 is frame x 1000, the right edge: thumbnail x 256.
        assertEquals(256f, thumb.x(2000f), 1e-3f)
        assertEquals(512f, thumb.y(4100f), 1e-3f)
    }

    private fun AnswerLog.copyWithoutFace() = AnswerLog(GenderResult(Gender.FEMALE, 0.71f), AnswerSource.BODY, body, null, null, nanos)

    private fun JsonObject.text(key: String): String = this[key]!!.jsonPrimitive.content

    private fun JsonObject.obj(key: String): JsonObject = this[key]!!.jsonObject

    @Test
    fun `the log line has the baby answer only when the age head gave one`() {
        val without = CaptureLog.json(entry(faceAnswer), timeMillis = 0L, backend = "cpu")
        assertFalse(
            "baby" in
                without["people"]!!
                    .jsonArray
                    .single()
                    .jsonObject
                    .obj("answer"),
        )
        val answer =
            AnswerLog(
                result = GenderResult(Gender.FEMALE, 0.98f),
                source = AnswerSource.FACE,
                body = null,
                face = face,
                faceGender = GenderResult(Gender.FEMALE, 0.98f),
                nanos = 1L,
                bodySkipped = true,
                baby = true,
                babyScore = BabyScore(2.5f, 6f, isBaby = true),
            )
        val json = CaptureLog.json(entry(answer, rule = HideRule.BABY), timeMillis = 0L, backend = "cpu")
        val p = json["people"]!!.jsonArray.single().jsonObject
        assertEquals("SHOW", p.text("decision"))
        assertEquals("BABY", p.text("rule"))
        val baby = p.obj("answer").obj("baby")
        assertTrue(baby["isBaby"]!!.jsonPrimitive.boolean)
        assertEquals(2.5, baby["babyLogOdds"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(6.0, baby["childLogOdds"]!!.jsonPrimitive.double, 1e-6)
    }
}

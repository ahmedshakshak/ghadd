package com.ghadd.feature.shield.report

import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.GpuGenderSkip
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldPause
import com.ghadd.feature.shield.ShieldState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

/** Decision 0046 (amended 2026-12-18): a report says why it is empty. */
class ShieldReportStateTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val settings = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.SMART_STRICT, coverAds = false)

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.takeIf { it.isString }?.content

    @Test
    fun `an empty report right after switching on says the shield was off`() {
        var now = 1_800_000_000_000L
        val root = File(temp.root, "debug")
        val store = DebugReportStore(root, File(temp.root, "share"), clock = { now })
        store.setEnabled(true)
        now += 4_500
        val shield =
            ShieldReportState().toJson(
                settings,
                uptimeMillis = 9_000,
                wallMillis = now,
                state = ShieldState.Disabled,
                pause = null,
            )

        val report = store.freeze(null, mapOf("appVersion" to "1.0.1"), shield)!!

        val json = Json.parseToJsonElement(File(root, "reports/${report.id}/report.json").readText()).jsonObject
        assertEquals(0L, json["captures"]!!.jsonPrimitive.long)
        assertEquals(4L, json["recordingSeconds"]!!.jsonPrimitive.long)
        assertEquals("1.0.1", json.text("appVersion"))
        val state = json["shield"]!!.jsonObject
        assertFalse(state["accessibilityConnected"]!!.jsonPrimitive.boolean)
        assertEquals("off", state.text("state"))
        assertEquals("off", state.text("models"))
        assertFalse(state["paused"]!!.jsonPrimitive.boolean)
        assertEquals(JsonNull, state["frontApp"])
        val hide = state["settings"]!!.jsonObject
        assertEquals("WOMEN", hide.text("target"))
        assertEquals("SMART_STRICT", hide.text("mode"))
        assertTrue(hide["hidePeople"]!!.jsonPrimitive.boolean)
        assertFalse(hide["coverAds"]!!.jsonPrimitive.boolean)
        assertTrue(state["skipsLastMinute"]!!.jsonObject.isEmpty())
    }

    @Test
    fun `a paused shield reports its models, the pause, the front app and the skips`() {
        val report = ShieldReportState()
        report.models = ModelState.Ready("detector gpu, classifier cpu, face path off")
        report.frontApp = "com.instagram.android"
        report.skips.add(SkipReason.PAUSED, 5_000)
        report.skips.add(SkipReason.PAUSED, 6_000)
        report.skips.add(SkipReason.SCREEN_OFF, 6_500)
        val now = 1_800_000_000_000L
        val until = now + 15 * 60_000L

        val json =
            report.toJson(
                settings,
                uptimeMillis = 7_000,
                wallMillis = now,
                state = ShieldState.PausedByUser(until),
                pause = ShieldPause(until),
            )

        assertTrue(json["accessibilityConnected"]!!.jsonPrimitive.boolean)
        assertEquals("paused_by_user", json.text("state"))
        assertEquals("ready", json.text("models"))
        assertEquals("detector gpu, classifier cpu, face path off", json.text("backend"))
        assertTrue(json["paused"]!!.jsonPrimitive.boolean)
        assertEquals(Instant.ofEpochMilli(until).toString(), json.text("pausedUntil"))
        assertEquals("com.instagram.android", json.text("frontApp"))
        assertEquals("""{"paused":2,"screen_off":1}""", json["skipsLastMinute"].toString())
    }

    /** Decision 0055: the light mode setting, the measured gender-model time and whether light mode runs. */
    @Test
    fun `the report says whether light mode runs, and why`() {
        val report = ShieldReportState()
        report.models = ModelState.Ready("detector cpu, classifier cpu, face path off", genderModelMillis = 1614L)
        val slow = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertEquals(1614L, slow["genderModelMs"]!!.jsonPrimitive.long)
        assertTrue(slow["lightModeActive"]!!.jsonPrimitive.boolean)
        val hide = slow["settings"]!!.jsonObject
        assertEquals("AUTOMATIC", hide.text("lightMode"))
        assertTrue("Smart Strict covers the rest by default", hide["coverRest"]!!.jsonPrimitive.boolean)
        assertEquals(false, hide["safetyCheckFirst"]!!.jsonPrimitive.boolean)

        report.models = ModelState.Ready("detector gpu, classifier gpu, face path off", genderModelMillis = 39L)
        val fast = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertFalse(fast["lightModeActive"]!!.jsonPrimitive.boolean)
        val forced = settings.copy(lightMode = LightMode.ON, coverRest = false)
        val on = report.toJson(forced, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertTrue(on["lightModeActive"]!!.jsonPrimitive.boolean)
        assertEquals("ON", on["settings"]!!.jsonObject.text("lightMode"))
        assertFalse(on["settings"]!!.jsonObject["coverRest"]!!.jsonPrimitive.boolean)
        // Before the models open there is no time and no verdict.
        report.models = ModelState.Loading
        val loading = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertNull(loading["genderModelMs"])
        assertNull(loading["lightModeActive"])
    }

    /** Decision 0058: the floating pause button's switch, and whether the user dragged it to the X. */
    @Test
    fun `the settings block records the pause button`() {
        val report = ShieldReportState()
        val on = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertTrue(on["settings"]!!.jsonObject["pauseButton"]!!.jsonPrimitive.boolean)
        assertFalse(on["settings"]!!.jsonObject["pauseButtonHidden"]!!.jsonPrimitive.boolean)
        val onX = report.toJson(settings.withPauseButtonOnX(), uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertTrue(onX["settings"]!!.jsonObject["pauseButton"]!!.jsonPrimitive.boolean)
        assertTrue(onX["settings"]!!.jsonObject["pauseButtonHidden"]!!.jsonPrimitive.boolean)
        val off =
            report.toJson(
                settings.withPauseButton(false),
                uptimeMillis = 0,
                wallMillis = 0,
                state = ShieldState.Disabled,
                pause = null,
            )
        assertFalse(off["settings"]!!.jsonObject["pauseButton"]!!.jsonPrimitive.boolean)
    }

    /** Decision 0061: the look covers have now, and the strength and cell size of the blur. */
    @Test
    fun `the settings block records how covers look`() {
        val report = ShieldReportState()
        val solid = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertEquals("SOLID", solid["settings"]!!.jsonObject.text("coverLook"))
        assertEquals(50, solid["settings"]!!.jsonObject["blurStrength"]!!.jsonPrimitive.int)
        assertNull(solid["frostedCovers"])
        val blurred =
            report.toJson(
                settings.copy(coverLook = CoverLook.BLURRED, blurStrength = 100),
                uptimeMillis = 0,
                wallMillis = 0,
                state = ShieldState.Disabled,
                pause = null,
            )
        assertEquals("BLURRED", blurred["settings"]!!.jsonObject.text("coverLook"))
        assertEquals(100, blurred["settings"]!!.jsonObject["blurStrength"]!!.jsonPrimitive.int)
        assertEquals(BlurStrength.MAX_CELL_DP.toInt(), blurred["settings"]!!.jsonObject["blurCellDp"]!!.jsonPrimitive.int)
        // Blur after it shows blurs by default.
        val blurMode = report.toJson(settings.copy(shieldMode = ShieldMode.BLUR), 0, 0, ShieldState.Disabled, null)
        assertEquals("BLURRED", blurMode["settings"]!!.jsonObject.text("coverLook"))
    }

    /** Decision 0057: which gender model runs, and what the attempt on the graphics chip did. */
    @Test
    fun `the report says which gender model runs and why`() {
        val report = ShieldReportState()
        val m31 = ChipIdentity("Samsung", "Exynos 9611", "exynos9611")

        fun shield(status: GenderModelStatus?): JsonObject {
            report.models = ModelState.Ready("detector cpu, classifier gpu, face path off", status?.runMillis ?: 1217L, status, m31)
            return report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        }

        // In use on a Galaxy M31. Light mode reads the time of the model in use: 233 ms is still slow.
        val used =
            GenderModelStatus(
                gpu = true,
                compileMillis = 4_600,
                runMillis = 233,
                defaultMillis = 1217,
                backend = "automatic",
            )
        val json = shield(used)
        assertEquals(233L, json["genderModelMs"]!!.jsonPrimitive.long)
        assertTrue(json["lightModeActive"]!!.jsonPrimitive.boolean)
        assertEquals(
            """{"inUse":"gpu","compileMs":4600,"runMs":233,"defaultMs":1217,"gpuBackend":"automatic",""" +
                """"chip":{"socManufacturer":"Samsung","socModel":"Exynos 9611","hardware":"exynos9611"}}""",
            json["genderModel"].toString(),
        )

        // A failed compile keeps LiteRT's error text, the backend and the chip.
        val failed =
            GenderModelStatus(
                skip = GpuGenderSkip.COMPILE_FAILED,
                detail = "LiteRtException: Failed to compile model",
                defaultMillis = 1217,
                backend = "automatic",
            )
        val model = shield(failed)["genderModel"]!!.jsonObject
        assertEquals("default", model.text("inUse"))
        assertEquals("compile failed", model.text("gpuNotUsed"))
        assertEquals("LiteRtException: Failed to compile model", model.text("detail"))
        assertEquals("automatic", model.text("gpuBackend"))
        assertEquals("Exynos 9611", model["chip"]!!.jsonObject.text("socModel"))
        assertNull(model["compileMs"])
        assertNull(model["runMs"])

        // Every other reason, with the words reports use.
        val reasons =
            GpuGenderSkip.entries.associateWith {
                shield(GenderModelStatus(skip = it, defaultMillis = 1217))["genderModel"]!!.jsonObject.text("gpuNotUsed")
            }
        assertEquals(
            listOf("no file", "fast phone", "compile failed", "not faster", "crash guard", "waiting for download"),
            reasons.values.toList(),
        )
        val late = shield(used.copy(gpu = false, skip = GpuGenderSkip.NOT_FASTER, runMillis = 2040))["genderModel"]!!.jsonObject
        assertEquals("not faster", late.text("gpuNotUsed"))
        assertNull("no compile cache", late["cache"])
        assertEquals(2040L, late["runMs"]!!.jsonPrimitive.long)

        // While the graphics chip compiles in the background, the shield runs the default model.
        val preparing = shield(GenderModelStatus(preparing = true, defaultMillis = 1217))["genderModel"]!!.jsonObject
        assertEquals("default", preparing.text("inUse"))
        assertTrue(preparing["preparing"]!!.jsonPrimitive.boolean)
        assertNull(preparing["gpuNotUsed"])

        // Android 11 has no chip names; they are null, not left out.
        report.models = ModelState.Ready("x", 1217L, failed, ChipIdentity(null, null, "qcom"))
        val old = report.toJson(settings, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null)
        assertEquals("""{"socManufacturer":null,"socModel":null,"hardware":"qcom"}""", old["genderModel"]!!.jsonObject["chip"].toString())

        // Before the first verdict there is no object.
        assertNull(shield(null)["genderModel"])
    }

    @Test
    fun `the download of the graphics chip model sits in the gender model object`() {
        val report = ShieldReportState()
        val waiting = GenderModelStatus(skip = GpuGenderSkip.WAITING_FOR_DOWNLOAD, defaultMillis = 1217)
        report.models = ModelState.Ready("detector cpu, classifier cpu", 1217L, waiting, null)

        fun download(status: GpuDownloadStatus?): JsonObject? =
            report
                .toJson(
                    null,
                    uptimeMillis = 0,
                    wallMillis = 0,
                    state = ShieldState.Disabled,
                    pause = null,
                    gpuDownload = status,
                )["genderModel"]!!
                .jsonObject["download"]
                ?.jsonObject

        val size = 77_837_520L
        val plain = report.toJson(null, uptimeMillis = 0, wallMillis = 0, state = ShieldState.Disabled, pause = null, gpuDownload = null)
        assertEquals("waiting for download", plain["genderModel"]!!.jsonObject.text("gpuNotUsed"))
        assertNull("nothing known yet", download(null))
        assertEquals(
            """{"state":"waiting for wifi","size":77837520}""",
            download(GpuDownloadStatus(GpuDownloadPhase.WAITING_FOR_WIFI, size = size)).toString(),
        )
        assertEquals(
            """{"state":"downloading","bytes":1048576,"size":77837520}""",
            download(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = 1_048_576, size = size)).toString(),
        )
        assertEquals(
            """{"state":"downloaded","size":77837520}""",
            download(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADED, size = size)).toString(),
        )
        assertEquals(
            """{"state":"failed","size":77837520,"reason":"HTTP 404"}""",
            download(GpuDownloadStatus(GpuDownloadPhase.FAILED, size = size, reason = "HTTP 404")).toString(),
        )
        assertEquals(
            """{"state":"not needed","reason":"fast phone"}""",
            download(GpuDownloadStatus(GpuDownloadPhase.NOT_NEEDED, reason = "fast phone")).toString(),
        )
    }

    @Test
    fun `missing models say why, and a pause that is over is no pause`() {
        val report = ShieldReportState()
        report.models = ModelState.Missing("no models.json")

        val json = report.toJson(null, uptimeMillis = 0, wallMillis = 2_000, state = ShieldState.ModelsMissing, pause = ShieldPause(1_000))

        assertEquals("models_missing", json.text("state"))
        assertEquals("missing", json.text("models"))
        assertEquals("no models.json", json.text("modelsMissingReason"))
        assertFalse(json["paused"]!!.jsonPrimitive.boolean)
        assertNull(json["pausedUntil"])
        assertNull("no settings before onboarding", json["settings"])
    }
}

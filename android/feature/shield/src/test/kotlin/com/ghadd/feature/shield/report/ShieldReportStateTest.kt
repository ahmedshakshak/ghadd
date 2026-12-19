package com.ghadd.feature.shield.report

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldPause
import com.ghadd.feature.shield.ShieldState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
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
        assertTrue(hide["safetyCheckFirst"]!!.jsonPrimitive.boolean)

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

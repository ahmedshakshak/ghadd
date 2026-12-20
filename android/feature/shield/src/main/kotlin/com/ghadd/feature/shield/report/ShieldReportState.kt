package com.ghadd.feature.shield.report

import android.os.SystemClock
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.FrostAvailability
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.feature.shield.ShieldPause
import com.ghadd.feature.shield.ShieldState
import com.ghadd.feature.shield.ShieldStatus
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import kotlin.math.roundToInt

/** Whether the detection models can run, for reports. */
internal sealed interface ModelState {
    /** The accessibility service is not running. */
    data object Off : ModelState

    data object Loading : ModelState

    /**
     * [backend]: where each model runs, such as "detector gpu, classifier cpu, face path off".
     * [genderModelMillis]: one run of the gender model in use (decision 0055).
     * [genderModel]: which gender model that is, and what the attempt on the graphics chip did
     * (decision 0057). [chip]: the phone's chip, to tell which chips fail.
     */
    data class Ready(
        val backend: String,
        val genderModelMillis: Long? = null,
        val genderModel: GenderModelStatus? = null,
        val chip: ChipIdentity? = null,
    ) : ModelState

    data class Missing(
        val reason: String,
    ) : ModelState
}

/**
 * The phone's chip, from Android's public build fields (decision 0057). [socManufacturer] and
 * [socModel] exist from Android 12 on. Says which chips cannot run the gender model for the
 * graphics chip. Not personal: every phone of one model has the same values.
 */
internal data class ChipIdentity(
    val socManufacturer: String?,
    val socModel: String?,
    val hardware: String?,
) {
    /** For the log line: "soc Samsung Exynos 9611, hardware exynos9611". */
    override fun toString(): String =
        listOfNotNull(
            listOfNotNull(socManufacturer, socModel).takeIf { it.isNotEmpty() }?.joinToString(" ", prefix = "soc "),
            hardware?.let { "hardware $it" },
        ).joinToString(", ").ifEmpty { "unknown" }
}

/**
 * The shield's state for `report.json` (decision 0046, amended 2026-12-18), so a report with no
 * captures still says why. The shield writes it; a report reads it on an IO thread. Package names
 * and counts only, no screen content.
 */
class ShieldReportState internal constructor() {
    @Volatile
    internal var models: ModelState = ModelState.Off

    /** The app the shield thinks is in front, or null before any. */
    @Volatile
    internal var frontApp: String? = null

    /** Why screen events started no capture. Counted on [SystemClock.uptimeMillis]. */
    internal val skips = SkipCounts()

    /** Decision 0060: the last ad peeks on Android 11 to 13, on [SystemClock.uptimeMillis]. */
    internal val peeks = PeekHistory()

    /** Decision 0061: whether frosted covers can show now. Null while the shield is off. */
    @Volatile
    internal var frost: FrostAvailability? = null

    /** The `shield` object of `report.json`. [settings] are the user's, as this build runs them. */
    fun toJson(
        settings: FilterSettings?,
        uptimeMillis: Long = SystemClock.uptimeMillis(),
        wallMillis: Long = System.currentTimeMillis(),
        state: ShieldState = ShieldStatus.state.value,
        pause: ShieldPause? = ShieldStatus.pause.value,
        gpuDownload: GpuDownloadStatus? = ShieldStatus.gpuDownload.value,
    ): JsonObject =
        buildJsonObject {
            put("accessibilityConnected", state !is ShieldState.Disabled)
            put("state", label(state))
            when (val models = models) {
                ModelState.Off -> put("models", "off")
                ModelState.Loading -> put("models", "loading")
                is ModelState.Ready -> {
                    put("models", "ready")
                    put("backend", models.backend)
                    // Decision 0055: the measured time and, with settings, whether light mode runs.
                    put("genderModelMs", models.genderModelMillis)
                    if (settings != null) put("lightModeActive", settings.lightMode.isOn(models.genderModelMillis))
                    models.genderModel?.let { put("genderModel", genderModel(it, models.chip, gpuDownload)) }
                }
                is ModelState.Missing -> {
                    put("models", "missing")
                    put("modelsMissingReason", models.reason)
                }
            }
            val paused = pause != null && !pause.isOver(wallMillis)
            put("paused", paused)
            if (paused) put("pausedUntil", pause?.untilMillis?.let { Instant.ofEpochMilli(it).toString() })
            put("frontApp", frontApp)
            if (settings != null) {
                putJsonObject("settings") {
                    put("target", settings.genderTarget.name)
                    put("hideAllPeople", settings.hideAllPeople)
                    put("sensitivity", (settings.hideThreshold * 1000f).roundToInt() / 1000.0)
                    put("mode", settings.shieldMode.name)
                    put("hidePeople", settings.hidePeople)
                    put("coverAds", settings.coverAds)
                    put("safetyCheckFirst", settings.safetyCheckFirstEffective)
                    put("lightMode", settings.lightMode.name)
                    put("coverRest", settings.coverRestEffective)
                    // Decision 0058: the switch, and whether the user dragged the button to the X.
                    put("pauseButton", settings.pauseButton)
                    put("pauseButtonHidden", settings.pauseButtonHidden)
                    // Decision 0061: how covers look, and the blur radius of frosted covers.
                    put("coverLook", settings.coverLook.name)
                    put("frostStrength", settings.frostStrength)
                    put("frostRadiusDp", settings.frostRadiusDp.roundToInt())
                }
            }
            frost?.let { put("frostedCovers", it.name) }
            putJsonObject("skipsLastMinute") {
                for ((reason, count) in skips.counts(uptimeMillis)) put(reason, count)
            }
            // Decision 0060: only after an ad peek, so other phones' reports do not change.
            peeks.json(uptimeMillis)?.let { put("adPeeks", it) }
        }

    /**
     * Decision 0057: the gender model in use, and what the attempt on the graphics chip did. Fields
     * with nothing to say are left out. The phone's model and Android version are already in `report.json`.
     */
    private fun genderModel(
        status: GenderModelStatus,
        chip: ChipIdentity?,
        download: GpuDownloadStatus?,
    ): JsonObject =
        buildJsonObject {
            put("inUse", status.inUse)
            if (status.preparing) put("preparing", true)
            status.skip?.let { put("gpuNotUsed", it.label) }
            status.detail?.let { put("detail", it) }
            status.compileMillis?.let { put("compileMs", it) }
            status.runMillis?.let { put("runMs", it) }
            status.defaultMillis?.let { put("defaultMs", it) }
            status.backend?.let { put("gpuBackend", it) }
            if (chip != null) {
                putJsonObject("chip") {
                    put("socManufacturer", chip.socManufacturer)
                    put("socModel", chip.socModel)
                    put("hardware", chip.hardware)
                }
            }
            // Decision 0057, amended: the Wi-Fi download of the file.
            if (download != null) {
                putJsonObject("download") {
                    put("state", download.phase.label)
                    download.bytes?.let { put("bytes", it) }
                    download.size?.let { put("size", it) }
                    download.reason?.let { put("reason", it) }
                }
            }
        }

    private fun label(state: ShieldState): String =
        when (state) {
            ShieldState.Disabled -> "off"
            is ShieldState.Running -> "running"
            ShieldState.ModelsMissing -> "models_missing"
            ShieldState.Paused -> "resting"
            is ShieldState.PausedByUser -> "paused_by_user"
        }
}

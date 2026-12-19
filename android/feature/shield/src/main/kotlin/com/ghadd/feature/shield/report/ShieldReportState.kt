package com.ghadd.feature.shield.report

import android.os.SystemClock
import com.ghadd.core.model.FilterSettings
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
     * [genderModelMillis]: one gender-model run when the models opened (decision 0055).
     */
    data class Ready(
        val backend: String,
        val genderModelMillis: Long? = null,
    ) : ModelState

    data class Missing(
        val reason: String,
    ) : ModelState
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

    /** The `shield` object of `report.json`. [settings] are the user's, as this build runs them. */
    fun toJson(
        settings: FilterSettings?,
        uptimeMillis: Long = SystemClock.uptimeMillis(),
        wallMillis: Long = System.currentTimeMillis(),
        state: ShieldState = ShieldStatus.state.value,
        pause: ShieldPause? = ShieldStatus.pause.value,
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
                }
            }
            putJsonObject("skipsLastMinute") {
                for ((reason, count) in skips.counts(uptimeMillis)) put(reason, count)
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

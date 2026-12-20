package com.ghadd.feature.shield

import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.ShieldMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Duration

/** What the shield is doing, for the app's status screen. */
sealed interface ShieldState {
    /** The accessibility service is off, or the app does not implement [ShieldHost]. */
    data object Disabled : ShieldState

    /** Watching the screen. [modelsReady] is false while the models load. */
    data class Running(
        val mode: ShieldMode,
        val modelsReady: Boolean,
    ) : ShieldState

    /** No usable detection models. The app should say so; the shield hides nothing. */
    data object ModelsMissing : ShieldState

    /** Not working right now: screen off, the home screen, an allowlisted app or our own app in front, or onboarding not done. */
    data object Paused : ShieldState

    /**
     * The user paused the shield ([ShieldStatus.pause]): no captures, no overlay. The service itself
     * stays on; only the user can turn it off, in Android's accessibility settings.
     */
    data class PausedByUser(
        /** Wall-clock end of the pause, or null until the user resumes. */
        val untilMillis: Long?,
    ) : ShieldState
}

/** A pause the user asked for. [untilMillis] is wall clock; null means until resumed. */
data class ShieldPause(
    val untilMillis: Long?,
) {
    fun isOver(nowMillis: Long): Boolean = untilMillis != null && nowMillis >= untilMillis
}

/**
 * Process-wide shield status. The service writes [state], [lastApp], [genderModelMillis], [genderModel] and
 * [gpuDownload]; the app
 * reads them and sets the user's [pause]. The pause is kept in memory only: a restart of the app ends it.
 */
object ShieldStatus {
    private val mutableState = MutableStateFlow<ShieldState>(ShieldState.Disabled)
    private val mutablePause = MutableStateFlow<ShieldPause?>(null)
    private val mutableLastApp = MutableStateFlow<String?>(null)
    private val mutableGenderModelMillis = MutableStateFlow<Long?>(null)
    private val mutableGenderModel = MutableStateFlow<GenderModelStatus?>(null)
    private val mutableGpuDownload = MutableStateFlow<GpuDownloadStatus?>(null)
    private val mutableGpuModelsLanded = MutableStateFlow(0)

    val state: StateFlow<ShieldState> = mutableState.asStateFlow()

    /** The user's pause, or null. */
    val pause: StateFlow<ShieldPause?> = mutablePause.asStateFlow()

    /**
     * Package of the last app the shield watched: not ours and not the home screen. The app offers
     * to add it to the allowlist. Null before the first app.
     */
    val lastApp: StateFlow<String?> = mutableLastApp.asStateFlow()

    /**
     * Decision 0055: one gender-model run on this phone, in ms, measured when the shield opened its
     * models. Light mode on Automatic decides from it. Null while the shield is off or loading.
     */
    val genderModelMillis: StateFlow<Long?> = mutableGenderModelMillis.asStateFlow()

    /**
     * Decision 0057: which gender model the shield runs, the default one or the one for the graphics
     * chip, and why. Null while the shield is off or loading.
     */
    val genderModel: StateFlow<GenderModelStatus?> = mutableGenderModel.asStateFlow()

    /**
     * Decision 0057, amended: the download of the graphics chip model. The shield and the download
     * job write it. Null until either has looked.
     */
    val gpuDownload: StateFlow<GpuDownloadStatus?> = mutableGpuDownload.asStateFlow()

    /** Counts graphics chip model files the job put in place. A waiting shield tries each new one. */
    internal val gpuModelsLanded: StateFlow<Int> = mutableGpuModelsLanded.asStateFlow()

    /** Stops captures and removes covers for [duration], or until [resume] when it is null. */
    fun pause(
        duration: Duration?,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        mutablePause.value = ShieldPause(duration?.let { nowMillis + it.inWholeMilliseconds })
    }

    fun resume() {
        mutablePause.value = null
    }

    /** Ends the pause if its time is up. */
    internal fun expirePause(nowMillis: Long) {
        mutablePause.update { if (it != null && it.isOver(nowMillis)) null else it }
    }

    internal fun set(state: ShieldState) {
        mutableState.value = state
    }

    internal fun setLastApp(packageName: String) {
        mutableLastApp.value = packageName
    }

    internal fun setGenderModelMillis(millis: Long?) {
        mutableGenderModelMillis.value = millis
    }

    internal fun setGenderModel(status: GenderModelStatus?) {
        mutableGenderModel.value = status
    }

    internal fun setGpuDownload(status: GpuDownloadStatus?) {
        mutableGpuDownload.value = status
    }

    internal fun gpuModelLanded() {
        mutableGpuModelsLanded.update { it + 1 }
    }
}

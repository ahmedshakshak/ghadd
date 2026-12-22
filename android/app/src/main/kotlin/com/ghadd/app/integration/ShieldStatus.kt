package com.ghadd.app.integration

import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.time.Duration
import com.ghadd.feature.shield.ShieldStatus as ShieldServiceStatus

/** Seam between the app and `feature:shield`. */
interface ShieldStatus {
    /** What the shield service is doing. [ShieldState.Disabled] while the user has it switched off. */
    val state: Flow<ShieldState>

    /** True while the accessibility service runs. */
    val accessibilityEnabled: Flow<Boolean>
        get() = state.map { it !is ShieldState.Disabled }.distinctUntilChanged()

    /** Package of the last app the shield watched, for "allow this app". Null before any. */
    val lastApp: Flow<String?> get() = flowOf(null)

    /** Decision 0055: one gender-model run on this phone, in ms, once the shield's models are open. Null before. */
    val genderModelMillis: Flow<Long?> get() = flowOf(null)

    /** Decision 0057: the Wi-Fi download of the gender model for the graphics chip, on slow phones. Null before the first check. */
    val gpuDownload: Flow<GpuDownloadStatus?> get() = flowOf(null)

    /** Stops captures and covers for [duration], or until [resume] when it is null. The service stays on. */
    fun pause(duration: Duration?) = Unit

    fun resume() = Unit
}

/**
 * Reads the shield service's process-wide status. The service runs in the app's process and
 * reports [ShieldState.Disabled] until the user switches it on in Android's accessibility settings.
 */
class ServiceShieldStatus : ShieldStatus {
    override val state: Flow<ShieldState> = ShieldServiceStatus.state
    override val lastApp: Flow<String?> = ShieldServiceStatus.lastApp
    override val genderModelMillis: Flow<Long?> = ShieldServiceStatus.genderModelMillis
    override val gpuDownload: Flow<GpuDownloadStatus?> = ShieldServiceStatus.gpuDownload

    override fun pause(duration: Duration?) = ShieldServiceStatus.pause(duration)

    override fun resume() = ShieldServiceStatus.resume()
}

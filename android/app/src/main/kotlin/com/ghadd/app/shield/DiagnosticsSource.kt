package com.ghadd.app.shield

import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.MotionSummary
import com.ghadd.feature.shield.ShieldDiagnostics
import com.ghadd.feature.shield.ShieldStatus

/** Reads the shield's in-memory latency numbers (decision 0035). */
fun interface DiagnosticsSource {
    fun metrics(): List<MetricSummary>

    /** How covers followed scrolling (phone review item 24). Null when this source has none. */
    fun motion(): MotionSummary? = null

    /** Which gender model the shield runs, and why (decision 0057). Null while it has no models open. */
    fun genderModel(): GenderModelStatus? = null

    /** The download of the graphics chip model (decision 0057, amended). Null before anyone looked. */
    fun gpuDownload(): GpuDownloadStatus? = null

    companion object {
        /** The shield service runs in the app's process, so its numbers are in memory here. */
        val SHIELD =
            object : DiagnosticsSource {
                override fun metrics(): List<MetricSummary> = ShieldDiagnostics.metrics.summary()

                override fun motion(): MotionSummary = ShieldDiagnostics.motion.snapshot()

                override fun genderModel(): GenderModelStatus? = ShieldStatus.genderModel.value

                override fun gpuDownload(): GpuDownloadStatus? = ShieldStatus.gpuDownload.value
            }
    }
}

package com.ghadd.app.shield

import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.MotionSummary
import com.ghadd.feature.shield.ShieldDiagnostics

/** Reads the shield's in-memory latency numbers (decision 0035). */
fun interface DiagnosticsSource {
    fun metrics(): List<MetricSummary>

    /** How covers followed scrolling (phone review item 24). Null when this source has none. */
    fun motion(): MotionSummary? = null

    companion object {
        /** The shield service runs in the app's process, so its numbers are in memory here. */
        val SHIELD =
            object : DiagnosticsSource {
                override fun metrics(): List<MetricSummary> = ShieldDiagnostics.metrics.summary()

                override fun motion(): MotionSummary = ShieldDiagnostics.motion.snapshot()
            }
    }
}

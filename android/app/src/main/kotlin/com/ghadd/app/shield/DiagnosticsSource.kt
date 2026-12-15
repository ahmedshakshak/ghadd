package com.ghadd.app.shield

import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.ShieldDiagnostics

/** Reads the shield's in-memory latency numbers (decision 0035). */
fun interface DiagnosticsSource {
    fun metrics(): List<MetricSummary>

    companion object {
        /** The shield service runs in the app's process, so its numbers are in memory here. */
        val SHIELD = DiagnosticsSource { ShieldDiagnostics.metrics.summary() }
    }
}

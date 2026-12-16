package com.ghadd.app.ui.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.shield.DiagnosticsSource
import com.ghadd.app.shield.WrongCoverLog
import com.ghadd.feature.shield.MetricSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Wrong covers reported in one app. [label] falls back to the package name. */
data class WrongCoverCount(
    val packageName: String,
    val label: String,
    val count: Int,
)

data class DiagnosticsUiState(
    val metrics: List<MetricSummary> = emptyList(),
    val wrongCovers: List<WrongCoverCount> = emptyList(),
    /** The shield's developer view ([com.ghadd.core.model.FilterSettings.showDetections]). */
    val showDetections: Boolean = false,
)

/** The hidden Diagnostics screen (decisions 0035, 0036, 0044). Reads local numbers only. */
class DiagnosticsViewModel(
    private val source: DiagnosticsSource,
    private val wrongCovers: WrongCoverLog,
    private val apps: InstalledApps,
    private val settings: SettingsStore,
) : ViewModel() {
    private val metrics = MutableStateFlow(source.metrics())
    private val labels = MutableStateFlow<Map<String, String>>(emptyMap())

    val state: StateFlow<DiagnosticsUiState> =
        combine(metrics, wrongCovers.counts, labels, settings.settings) { m, counts, names, current ->
            DiagnosticsUiState(
                metrics = m,
                wrongCovers =
                    counts
                        .map { (pkg, count) -> WrongCoverCount(pkg, names[pkg] ?: pkg, count) }
                        .sortedWith(compareByDescending<WrongCoverCount> { it.count }.thenBy { it.label.lowercase() }),
                showDetections = current?.showDetections == true,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DiagnosticsUiState(metrics = metrics.value))

    init {
        viewModelScope.launch { labels.value = apps.launchable().associate { it.packageName to it.label } }
    }

    /** Reads the newest numbers. The screen calls it on resume and on Refresh. */
    fun refresh() {
        metrics.value = source.metrics()
    }

    fun clearWrongCovers() = wrongCovers.clear()

    /** Turns the shield's developer view on or off (decision 0044). */
    fun setShowDetections(on: Boolean) {
        viewModelScope.launch { settings.update { it.copy(showDetections = on) } }
    }
}

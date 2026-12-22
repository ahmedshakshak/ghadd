package com.ghadd.app.ui.reports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.shield.DebugReports
import com.ghadd.feature.shield.report.DebugReport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/** One saved report on screen. [appLabel] falls back to the package name. */
data class ReportItem(
    val report: DebugReport,
    val appLabel: String?,
)

data class ReportsUiState(
    /** "Help improve detection" is on. */
    val enabled: Boolean = false,
    val reports: List<ReportItem> = emptyList(),
)

/** Saved debug reports (decision 0046): report a miss, add a note, share, delete. */
class ReportsViewModel(
    private val reports: DebugReports,
    private val apps: InstalledApps? = null,
) : ViewModel() {
    private val labels = MutableStateFlow<Map<String, String>>(emptyMap())

    val state: StateFlow<ReportsUiState> =
        combine(reports.enabled, reports.reports, labels) { on, list, names ->
            ReportsUiState(on, list.map { ReportItem(it, it.packageName?.let { pkg -> names[pkg] ?: pkg }) })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ReportsUiState())

    init {
        viewModelScope.launch {
            reports.prune()
            labels.value = apps?.launchable()?.associate { it.packageName to it.label }.orEmpty()
        }
    }

    /** Freezes the last minute with [note]. */
    fun reportMiss(note: String) {
        viewModelScope.launch { reports.reportMiss(note) }
    }

    fun setNote(
        id: String,
        note: String,
    ) {
        viewModelScope.launch { reports.setNote(id, note) }
    }

    fun delete(id: String) {
        viewModelScope.launch { reports.delete(id) }
    }

    /** Saves [note], zips report [id] with it, then hands the file to [share] on the main thread. */
    fun share(
        id: String,
        note: String,
        share: (File) -> Unit,
    ) {
        viewModelScope.launch {
            reports.setNote(id, note)
            reports.zip(id)?.let(share)
        }
    }
}

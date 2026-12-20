package com.ghadd.app.ui.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.shield.DiagnosticsSource
import com.ghadd.app.shield.WrongCoverLog
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.MotionSummary
import com.ghadd.feature.vpn.DnsSpeedSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Wrong covers reported in one app. [label] falls back to the package name. */
data class WrongCoverCount(
    val packageName: String,
    val label: String,
    val count: Int,
)

data class DiagnosticsUiState(
    val metrics: List<MetricSummary> = emptyList(),
    /** How covers followed scrolling (phone review item 24). */
    val motion: MotionSummary? = null,
    /** Which gender model the shield runs, and why (decision 0057). Null while the shield has no models open. */
    val genderModel: GenderModelStatus? = null,
    /** The download of the graphics chip model (decision 0057, amended). */
    val gpuDownload: GpuDownloadStatus? = null,
    /** The site filter's speed numbers (phone review item 26). */
    val dns: DnsSpeedSummary = DnsSpeedSummary(),
    val wrongCovers: List<WrongCoverCount> = emptyList(),
    /** The shield's developer view ([com.ghadd.core.model.FilterSettings.showDetections]). */
    val showDetections: Boolean = false,
    /** "Help improve detection" is on, so "Report a miss" has a minute to save (decision 0046). */
    val keepReports: Boolean = false,
    val reportCount: Int = 0,
    /** Decision 0061: the chosen cover look and the blur radius of frosted covers. Null before settings load. */
    val coverLook: CoverLook? = null,
    val frostRadiusDp: Int = 0,
    val shieldMode: ShieldMode = ShieldMode.SMART_STRICT,
)

/** The hidden Diagnostics screen (decisions 0035, 0036, 0044). Reads local numbers only. */
class DiagnosticsViewModel(
    private val source: DiagnosticsSource,
    private val wrongCovers: WrongCoverLog,
    private val apps: InstalledApps,
    private val settings: SettingsStore,
    private val reports: DebugReports? = null,
    /** The site filter's speed numbers, kept by the VPN in this process. */
    private val dnsSpeed: () -> DnsSpeedSummary = { DnsSpeedSummary() },
) : ViewModel() {
    private val metrics = MutableStateFlow(source.metrics())
    private val motion = MutableStateFlow(source.motion())
    private val genderModel = MutableStateFlow(source.genderModel() to source.gpuDownload())
    private val dns = MutableStateFlow(dnsSpeed())
    private val labels = MutableStateFlow<Map<String, String>>(emptyMap())

    val state: StateFlow<DiagnosticsUiState> =
        combine(
            combine(metrics, combine(motion, genderModel, ::Pair), dns, ::Triple),
            wrongCovers.counts,
            labels,
            settings.settings,
            combine(reports?.enabled ?: flowOf(false), reports?.reports ?: flowOf(emptyList())) { on, saved -> on to saved.size },
        ) { (m, shield, speed), counts, names, current, (keep, saved) ->
            DiagnosticsUiState(
                metrics = m,
                motion = shield.first,
                genderModel = shield.second.first,
                gpuDownload = shield.second.second,
                dns = speed,
                wrongCovers =
                    counts
                        .map { (pkg, count) -> WrongCoverCount(pkg, names[pkg] ?: pkg, count) }
                        .sortedWith(compareByDescending<WrongCoverCount> { it.count }.thenBy { it.label.lowercase() }),
                showDetections = current?.showDetections == true,
                keepReports = keep,
                reportCount = saved,
                coverLook = current?.coverLook,
                frostRadiusDp = current?.frostRadiusDp?.roundToInt() ?: 0,
                shieldMode = current?.shieldMode ?: ShieldMode.SMART_STRICT,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            DiagnosticsUiState(
                metrics = metrics.value,
                motion = motion.value,
                genderModel = genderModel.value.first,
                gpuDownload = genderModel.value.second,
                dns = dns.value,
            ),
        )

    init {
        viewModelScope.launch { labels.value = apps.launchable().associate { it.packageName to it.label } }
    }

    /** Reads the newest numbers. The screen calls it on resume and on Refresh. */
    fun refresh() {
        metrics.value = source.metrics()
        motion.value = source.motion()
        genderModel.value = source.genderModel() to source.gpuDownload()
        dns.value = dnsSpeed()
    }

    fun clearWrongCovers() = wrongCovers.clear()

    /** Freezes the last minute into a report, then [then] runs, for example to open the reports (decision 0046). */
    fun reportMiss(then: () -> Unit) {
        viewModelScope.launch {
            reports?.reportMiss()
            then()
        }
    }

    /** Turns the shield's developer view on or off (decision 0044). */
    fun setShowDetections(on: Boolean) {
        viewModelScope.launch { settings.update { it.copy(showDetections = on) } }
    }
}

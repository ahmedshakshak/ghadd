package com.ghadd.app.ui.diagnostics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.settings.rememberFrostAvailability
import com.ghadd.app.ui.settings.standardLookName
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FrostAvailability
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.GpuGenderSkip
import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.MotionSummary
import com.ghadd.feature.shield.MoveSource
import com.ghadd.feature.shield.ShieldMetric
import com.ghadd.feature.vpn.DnsSpeedSummary
import java.util.Locale

/** Hidden screen: long-press the version on About (decision 0035). */
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onBack: () -> Unit,
    onOpenReports: () -> Unit = {},
    frostAvailability: @Composable () -> FrostAvailability = { rememberFrostAvailability() },
) {
    val state by viewModel.state.collectAsState()
    val frost = frostAvailability()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ScreenScaffold(stringResource(R.string.diag_title), stringResource(R.string.navigate_up), onBack) {
        Hint(stringResource(R.string.diag_intro))
        SectionTitle(stringResource(R.string.diag_section_latency))
        state.metrics.filterNot { it.metric.isStage }.forEach { MetricRow(it) }
        SectionTitle(stringResource(R.string.diag_section_stages))
        Hint(stringResource(R.string.diag_stages_intro))
        state.metrics.filter { it.metric.isStage }.forEach { MetricRow(it) }
        if (state.genderModel != null || state.gpuDownload != null) GenderModelRows(state.genderModel, state.gpuDownload)
        state.motion?.let { MotionRows(it) }
        FrostRows(frost, state)
        FilterSpeed(state.dns)
        OutlinedButton(onClick = viewModel::refresh) { Text(stringResource(R.string.diag_refresh)) }
        SectionTitle(stringResource(R.string.diag_section_wrong))
        if (state.wrongCovers.isEmpty()) {
            Body(stringResource(R.string.diag_wrong_none))
        } else {
            state.wrongCovers.forEach { Body(stringResource(R.string.diag_wrong_count, it.label, it.count)) }
            TextButton(onClick = viewModel::clearWrongCovers) { Text(stringResource(R.string.diag_clear_wrong)) }
        }
        SectionTitle(stringResource(R.string.reports_title))
        if (state.keepReports) {
            Hint(stringResource(R.string.diag_report_hint))
            Button(onClick = { viewModel.reportMiss(onOpenReports) }) { Text(stringResource(R.string.reports_report_miss)) }
        } else {
            Hint(stringResource(R.string.reports_off))
        }
        OutlinedButton(onClick = onOpenReports) {
            Text(pluralStringResource(R.plurals.settings_reports_count, state.reportCount, state.reportCount))
        }
        SectionTitle(stringResource(R.string.diag_section_developer))
        SwitchRow(
            checked = state.showDetections,
            onChange = viewModel::setShowDetections,
            title = stringResource(R.string.diag_show_detections),
            details = listOf(stringResource(R.string.diag_show_detections_hint)),
        )
    }
}

/** Decision 0061: can this phone frost covers now, and why not. Then the chosen look. */
@Composable
private fun FrostRows(
    availability: FrostAvailability,
    state: DiagnosticsUiState,
) {
    SectionTitle(stringResource(R.string.diag_section_frost))
    Body(
        stringResource(
            when (availability) {
                FrostAvailability.AVAILABLE -> R.string.diag_frost_available
                FrostAvailability.OLD_ANDROID -> R.string.diag_frost_old
                FrostAvailability.BATTERY_SAVER -> R.string.diag_frost_battery
                FrostAvailability.OFF_ON_PHONE -> R.string.diag_frost_phone
            },
        ),
    )
    val look = state.coverLook ?: return
    val name = stringResource(if (look == CoverLook.FROSTED) R.string.cover_look_frosted else standardLookName(state.shieldMode))
    Hint(stringResource(R.string.diag_frost_choice, name, state.frostRadiusDp))
}

@Composable
private fun MetricRow(summary: MetricSummary) {
    Column {
        Text(stringResource(summary.metric.label()), style = MaterialTheme.typography.bodyLarge)
        Hint(stringResource(R.string.diag_metric_values, millis(summary.p50Millis), millis(summary.p95Millis), summary.count))
        summary.metric.budgetP95Millis?.let { budget ->
            Hint(stringResource(if (summary.overBudget) R.string.diag_budget_over else R.string.diag_budget_ok, budget.toInt()))
        }
    }
}

/**
 * Decision 0057: which gender model the shield runs, the default one or the one for the graphics chip, and why.
 * Amended: the Wi-Fi download of that model.
 */
@Composable
private fun GenderModelRows(
    model: GenderModelStatus?,
    download: GpuDownloadStatus?,
) {
    SectionTitle(stringResource(R.string.diag_section_gender_model))
    Column {
        if (model != null) {
            val inUse = if (model.gpu) R.string.diag_gender_model_gpu else R.string.diag_gender_model_default
            Text(stringResource(inUse), style = MaterialTheme.typography.bodyLarge)
            val why = if (model.preparing) R.string.diag_gender_model_preparing else model.skip?.label()
            why?.let { Hint(stringResource(it)) }
            val compile = model.compileMillis
            val run = model.runMillis
            if (compile != null && run != null) {
                Hint(stringResource(R.string.diag_gender_model_times, millis(compile), millis(run), millis(model.defaultMillis)))
            } else {
                model.defaultMillis?.let { Hint(stringResource(R.string.diag_gender_model_default_time, millis(it))) }
            }
        }
        download?.let { Hint(downloadLine(it)) }
    }
}

@Composable
private fun downloadLine(download: GpuDownloadStatus): String {
    val size = megabytes(download.size)
    return when (download.phase) {
        GpuDownloadPhase.NOT_NEEDED -> stringResource(R.string.diag_gpu_download_not_needed)
        GpuDownloadPhase.WAITING_FOR_WIFI -> stringResource(R.string.diag_gpu_download_waiting, size)
        GpuDownloadPhase.DOWNLOADING -> stringResource(R.string.diag_gpu_download_running, megabytes(download.bytes ?: 0L), size)
        GpuDownloadPhase.DOWNLOADED -> stringResource(R.string.diag_gpu_download_done, size)
        GpuDownloadPhase.FAILED ->
            stringResource(R.string.diag_gpu_download_failed, download.reason ?: stringResource(R.string.diag_no_value))
    }
}

/** Bytes as megabytes with one decimal, Latin digits (decision 0050). */
@Composable
private fun megabytes(bytes: Long?): String =
    if (bytes == null) {
        stringResource(R.string.diag_no_value)
    } else {
        stringResource(R.string.diag_megabytes, String.format(Locale.US, "%.1f", bytes / 1_000_000.0))
    }

@StringRes
private fun GpuGenderSkip.label(): Int =
    when (this) {
        GpuGenderSkip.NO_FILE -> R.string.diag_gender_model_no_file
        GpuGenderSkip.FAST_PHONE -> R.string.diag_gender_model_fast_phone
        GpuGenderSkip.COMPILE_FAILED -> R.string.diag_gender_model_compile_failed
        GpuGenderSkip.NOT_FASTER -> R.string.diag_gender_model_not_faster
        GpuGenderSkip.CRASH_GUARD -> R.string.diag_gender_model_crash_guard
        GpuGenderSkip.WAITING_FOR_DOWNLOAD -> R.string.diag_gender_model_waiting_download
    }

/** Phone review item 24: how covers followed scrolling. */
@Composable
private fun MotionRows(m: MotionSummary) {
    SectionTitle(stringResource(R.string.diag_section_scroll))
    Hint(stringResource(R.string.diag_scroll_intro))
    val by = m.coversBy
    Body(
        stringResource(
            R.string.diag_scroll_moved,
            by[MoveSource.ANCHOR] ?: 0L,
            by[MoveSource.DISTANCE] ?: 0L,
            by[MoveSource.SHIFT] ?: 0L,
            by[MoveSource.NONE] ?: 0L,
        ),
    )
    Body(stringResource(R.string.diag_scroll_lag, pixels(m.lagMeanPx), pixels(m.lagP50Px), pixels(m.lagP95Px), m.lagSamples))
    Body(
        stringResource(
            R.string.diag_scroll_frames,
            m.roundsPerSecond?.toString() ?: stringResource(R.string.diag_no_value),
            micros(m.roundP50Micros),
            micros(m.roundP95Micros),
        ),
    )
    Body(stringResource(R.string.diag_scroll_shifts, m.confidentShifts, m.shifts, micros(m.shiftP50Micros)))
    Body(stringResource(R.string.diag_scroll_views, m.anchorsFound, m.anchorMisses))
}

@Composable
private fun pixels(value: Long?): String =
    value?.let { stringResource(R.string.diag_px, it.toInt()) } ?: stringResource(R.string.diag_no_value)

/** Microseconds as milliseconds with one decimal: view reads take well under a millisecond. */
@Composable
private fun micros(value: Long?): String =
    value?.let { stringResource(R.string.diag_millis_decimal, String.format(Locale.ROOT, "%.1f", it / 1000.0)) }
        ?: stringResource(R.string.diag_no_value)

/** Phone review item 26: where DNS answers came from and how long the resolvers took. */
@Composable
private fun FilterSpeed(dns: DnsSpeedSummary) {
    SectionTitle(stringResource(R.string.diag_section_dns))
    Hint(stringResource(R.string.diag_dns_intro))
    SpeedRow(
        R.string.diag_dns_sources,
        stringResource(R.string.diag_dns_sources_values, dns.local, dns.cacheHits, dns.staleHits, dns.upstream, dns.queries),
    )
    SpeedRow(
        R.string.diag_dns_upstream,
        stringResource(
            R.string.diag_dns_upstream_values,
            millis(dns.upstreamP50Millis),
            millis(dns.upstreamP95Millis),
            dns.upstreamSamples,
        ),
    )
    SpeedRow(R.string.diag_dns_winner, stringResource(R.string.diag_dns_winner_values, dns.primaryWins, dns.secondaryWins, dns.hedged))
    // Decision 0048: answers from the user's own server, and the queries Cloudflare or Quad9 answered for it.
    SpeedRow(
        R.string.diag_dns_user_server,
        stringResource(R.string.diag_dns_user_server_values, dns.userServerAnswers, dns.userServerFallbacks),
    )
    SpeedRow(
        R.string.diag_dns_problems,
        stringResource(R.string.diag_dns_problems_values, dns.timeouts, dns.upstreamFailures, dns.servfails, dns.overloaded),
    )
    SpeedRow(
        R.string.diag_dns_refused,
        stringResource(R.string.diag_dns_refused_values, dns.tcpResets, dns.portUnreachable, dns.refusalsHeldBack),
    )
    SpeedRow(R.string.diag_dns_load, stringResource(R.string.diag_dns_load_values, dns.inFlightPeak, dns.refreshes))
}

@Composable
private fun SpeedRow(
    @StringRes title: Int,
    values: String,
) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
        Hint(values)
    }
}

@Composable
private fun millis(value: Long?): String =
    value?.let { stringResource(R.string.diag_millis, it.toInt()) } ?: stringResource(R.string.diag_no_value)

@StringRes
private fun ShieldMetric.label(): Int =
    when (this) {
        ShieldMetric.COVER_FIRST -> R.string.diag_metric_cover_first
        ShieldMetric.COVER_AFTER_CHECK -> R.string.diag_metric_cover_after_check
        ShieldMetric.CAPTURE_TO_RESULT -> R.string.diag_metric_capture
        ShieldMetric.STAGE_SCREENSHOT -> R.string.diag_stage_screenshot
        ShieldMetric.STAGE_FRAME -> R.string.diag_stage_frame
        ShieldMetric.STAGE_PREPROCESS -> R.string.diag_stage_preprocess
        ShieldMetric.STAGE_DETECTOR -> R.string.diag_stage_detector
        ShieldMetric.STAGE_CLASSIFIER -> R.string.diag_stage_classifier
        ShieldMetric.STAGE_OVERLAY -> R.string.diag_stage_overlay
    }

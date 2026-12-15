package com.ghadd.app.ui.diagnostics

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.ShieldMetric

/** Hidden screen: long-press the version on About (decision 0035). */
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    ScreenScaffold(stringResource(R.string.diag_title), stringResource(R.string.navigate_up), onBack) {
        Hint(stringResource(R.string.diag_intro))
        SectionTitle(stringResource(R.string.diag_section_latency))
        state.metrics.forEach { MetricRow(it) }
        OutlinedButton(onClick = viewModel::refresh) { Text(stringResource(R.string.diag_refresh)) }
        SectionTitle(stringResource(R.string.diag_section_wrong))
        if (state.wrongCovers.isEmpty()) {
            Body(stringResource(R.string.diag_wrong_none))
        } else {
            state.wrongCovers.forEach { Body(stringResource(R.string.diag_wrong_count, it.label, it.count)) }
            TextButton(onClick = viewModel::clearWrongCovers) { Text(stringResource(R.string.diag_clear_wrong)) }
        }
    }
}

@Composable
private fun MetricRow(summary: MetricSummary) {
    Column {
        Text(stringResource(summary.metric.label()), style = MaterialTheme.typography.bodyLarge)
        Hint(stringResource(R.string.diag_metric_values, millis(summary.p50Millis), millis(summary.p95Millis), summary.count))
        val budget = summary.metric.budgetP95Millis.toInt()
        Hint(stringResource(if (summary.overBudget) R.string.diag_budget_over else R.string.diag_budget_ok, budget))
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
    }

package com.ghadd.app.ui.filter

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenTitle
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.uiLocale

@Composable
fun ActivityScreen(
    viewModel: ActivityViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ActivityContent(
        state = state,
        onBack = onBack,
        onBlockedOnly = viewModel::setBlockedOnly,
        onClear = viewModel::clear,
        onAllow = viewModel::allow,
        onRemoveAllowed = viewModel::removeAllowed,
        onRecording = viewModel::setRecording,
    )
}

/** A lazy list: the log holds up to 500 rows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityContent(
    state: ActivityUiState,
    onBack: () -> Unit,
    onBlockedOnly: (Boolean) -> Unit,
    onClear: () -> Unit,
    onAllow: (String) -> Unit,
    onRemoveAllowed: (String) -> Unit,
    onRecording: (Boolean) -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { ScreenTitle(stringResource(R.string.activity_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.navigate_up)) } },
                actions = {
                    if (state.recording) {
                        val clearLabel = stringResource(R.string.activity_clear_desc)
                        TextButton(onClick = onClear, modifier = Modifier.semantics { contentDescription = clearLabel }) {
                            Text(stringResource(R.string.activity_clear))
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { Body(stringResource(R.string.activity_body)) }
            item {
                SwitchRow(
                    checked = state.recording,
                    onChange = onRecording,
                    title = stringResource(R.string.activity_record),
                    details = listOf(stringResource(R.string.activity_record_desc)),
                )
            }
            item { AllowedSites(state.allowedDomains, onRemoveAllowed) }
            if (state.recording) {
                item {
                    FilterChip(
                        selected = state.blockedOnly,
                        onClick = { onBlockedOnly(!state.blockedOnly) },
                        label = { Text(stringResource(R.string.activity_blocked_only)) },
                    )
                }
            }
            val empty = state.empty
            if (state.rows.isEmpty() && empty != null) item { Hint(stringResource(empty.text())) }
            itemsIndexed(state.rows, key = { i, row -> "${row.timeMillis}/${row.name}/$i" }) { _, row ->
                ActivityRowView(row, onAllow)
            }
        }
    }
}

@Composable
private fun AllowedSites(
    domains: List<String>,
    onRemove: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.activity_allowed_title))
        Hint(stringResource(R.string.activity_allowed_body))
        if (domains.isEmpty()) Hint(stringResource(R.string.activity_allowed_empty))
        domains.forEach { domain ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                DomainText(domain, Modifier.weight(1f))
                val removeLabel = stringResource(R.string.activity_remove_for, isolate(domain))
                TextButton(onClick = { onRemove(domain) }, modifier = Modifier.semantics { contentDescription = removeLabel }) {
                    Text(stringResource(R.string.activity_remove))
                }
            }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun ActivityRowView(
    row: ActivityRow,
    onAllow: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        DomainText(row.name, Modifier.fillMaxWidth())
        val status =
            when (row.status) {
                ActivityStatus.BLOCKED -> R.string.activity_blocked
                ActivityStatus.ALLOWED -> R.string.activity_allowed
                ActivityStatus.REWRITTEN -> R.string.activity_rewritten
            }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(status),
                style = MaterialTheme.typography.labelLarge,
                color = if (row.status == ActivityStatus.BLOCKED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(8.dp))
            Hint(formatClockTime(row.timeMillis, uiLocale()))
        }
        row.listId?.let { Hint(stringResource(R.string.activity_list, activityListName(it))) }
        row.attribution?.let { Hint(stringResource(R.string.activity_source, isolate(it))) }
        if (row.canAllow) {
            val allowLabel = stringResource(R.string.activity_always_allow_for, isolate(row.name))
            OutlinedButton(onClick = { onAllow(row.name) }, modifier = Modifier.semantics { contentDescription = allowLabel }) {
                Text(stringResource(R.string.activity_always_allow))
            }
        }
        HorizontalDivider(Modifier.padding(top = 6.dp))
    }
}

@StringRes
private fun ActivityEmpty.text(): Int =
    when (this) {
        ActivityEmpty.RECORDING_OFF -> R.string.activity_empty_recording_off
        ActivityEmpty.FILTER_OFF -> R.string.activity_empty_off
        ActivityEmpty.FILTER_PAUSED -> R.string.activity_empty_paused
        ActivityEmpty.NOTHING_YET -> R.string.activity_empty_running
        ActivityEmpty.NOTHING_BLOCKED -> R.string.activity_empty_blocked
        ActivityEmpty.CLEARED -> R.string.activity_empty_cleared
    }

/** Domain names read left to right, also in Arabic. */
@Composable
private fun DomainText(
    domain: String,
    modifier: Modifier = Modifier,
) {
    Text(
        domain,
        style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
        modifier = modifier,
    )
}

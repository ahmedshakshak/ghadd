package com.ghadd.app.ui.filter

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.common.IgnoreListUiState
import com.ghadd.app.ui.common.IgnoredAppsContent

@Composable
fun FilterBypassScreen(
    viewModel: FilterBypassViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    FilterBypassContent(state, onBack, viewModel::setQuery) { app, ignored -> viewModel.setBypassed(app.packageName, ignored) }
}

/** "Apps the filter ignores": the same screen and words as "Apps the shield ignores" (item 8). */
@Composable
fun FilterBypassContent(
    state: IgnoreListUiState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onSetIgnored: (AppEntry, Boolean) -> Unit,
) {
    IgnoredAppsContent(
        title = stringResource(R.string.bypass_title),
        body = stringResource(R.string.bypass_body),
        state = state,
        onBack = onBack,
        onQuery = onQuery,
        onSetIgnored = onSetIgnored,
        note = stringResource(R.string.bypass_lockdown),
    )
}

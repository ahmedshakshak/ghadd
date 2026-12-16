package com.ghadd.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.ui.common.IgnoredAppsContent

/** "Apps the shield ignores": ignored apps on top, each with "Stop ignoring" (item 5). */
@Composable
fun AllowlistScreen(
    viewModel: AllowlistViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    IgnoredAppsContent(
        title = stringResource(R.string.allowlist_title),
        body = stringResource(R.string.allowlist_body),
        state = state,
        onBack = onBack,
        onQuery = viewModel::setQuery,
        onSetIgnored = { app, ignored -> viewModel.setAllowed(app.packageName, ignored) },
    )
}

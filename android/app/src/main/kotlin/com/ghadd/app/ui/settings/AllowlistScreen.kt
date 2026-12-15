package com.ghadd.app.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SwitchRow

@Composable
fun AllowlistScreen(
    viewModel: AllowlistViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ScreenScaffold(stringResource(R.string.allowlist_title), stringResource(R.string.navigate_up), onBack) {
        Body(stringResource(R.string.allowlist_body))
        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::setQuery,
            label = { Text(stringResource(R.string.allowlist_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            state.loading -> Body(stringResource(R.string.allowlist_loading))
            state.items.isEmpty() -> Body(stringResource(R.string.allowlist_empty))
            else ->
                state.items.forEach { item ->
                    SwitchRow(
                        checked = item.allowed,
                        onChange = { viewModel.setAllowed(item.app.packageName, it) },
                        title = item.app.label,
                    )
                }
        }
    }
}

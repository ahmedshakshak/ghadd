package com.ghadd.app.ui.filter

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
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SwitchRow

@Composable
fun FilterBypassScreen(
    viewModel: FilterBypassViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    FilterBypassContent(state, onBack, viewModel::setQuery, viewModel::setBypassed)
}

@Composable
fun FilterBypassContent(
    state: BypassUiState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onBypass: (String, Boolean) -> Unit,
) {
    ScreenScaffold(stringResource(R.string.bypass_title), stringResource(R.string.navigate_up), onBack) {
        Body(stringResource(R.string.bypass_body))
        Hint(stringResource(R.string.bypass_lockdown))
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            label = { Text(stringResource(R.string.bypass_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            state.loading -> Body(stringResource(R.string.bypass_loading))
            state.items.isEmpty() -> Body(stringResource(R.string.bypass_empty))
            else ->
                state.items.forEach { item ->
                    SwitchRow(
                        checked = item.bypassed,
                        onChange = { onBypass(item.app.packageName, it) },
                        title = item.app.label,
                    )
                }
        }
    }
}

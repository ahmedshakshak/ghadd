package com.ghadd.app.ui.settings

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.common.categoryNameRes
import com.ghadd.app.ui.common.formatListDate
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.listNameRes
import java.text.NumberFormat

@Composable
fun ListsScreen(
    viewModel: ListsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ListsContent(state, onBack, viewModel::toggleList, viewModel::toggleApp, viewModel::updateNow)
}

@Composable
fun ListsContent(
    state: ListsUiState,
    onBack: () -> Unit,
    onToggleList: (String, Boolean) -> Unit,
    onToggleApp: (String, Boolean) -> Unit,
    onUpdate: () -> Unit,
) {
    ScreenScaffold(stringResource(R.string.lists_title), stringResource(R.string.navigate_up), onBack) {
        if (state.firstRun) Body(stringResource(R.string.lists_first_run))
        state.generatedAt?.let { Hint(stringResource(R.string.lists_updated, formatListDate(it))) }
        OutlinedButton(onClick = onUpdate, enabled = !state.refreshing) {
            Text(stringResource(if (state.refreshing) R.string.lists_refreshing else R.string.action_update_now))
        }
        state.groups.forEach { group ->
            SectionTitle(categoryNameRes(group.category)?.let { stringResource(it) } ?: group.category)
            group.items.forEach { item ->
                SwitchRow(
                    checked = item.enabled,
                    onChange = { onToggleList(item.id, it) },
                    title = listNameRes(item.id)?.let { stringResource(it) } ?: item.id,
                    details =
                        listOf(
                            stringResource(R.string.lists_domains_count, NumberFormat.getIntegerInstance().format(item.count)),
                            stringResource(R.string.lists_license, isolate(item.license)),
                            isolate(item.attribution),
                        ),
                )
            }
        }
        if (state.observe.isNotEmpty()) {
            SectionTitle(stringResource(R.string.lists_observe_title))
            Hint(stringResource(R.string.lists_observe_body))
            state.observe.forEach { item ->
                SwitchRow(
                    checked = item.enabled,
                    onChange = { onToggleList(item.id, it) },
                    title = listNameRes(item.id)?.let { stringResource(it) } ?: item.id,
                    details =
                        listOf(
                            stringResource(R.string.lists_domains_count, NumberFormat.getIntegerInstance().format(item.count)),
                            stringResource(R.string.lists_license, isolate(item.license)),
                            isolate(item.attribution),
                        ),
                )
            }
        }
        if (state.apps.isNotEmpty()) {
            SectionTitle(stringResource(R.string.lists_apps_title))
            Hint(stringResource(R.string.lists_apps_body))
            state.apps.forEach { app ->
                SwitchRow(
                    checked = app.enabled,
                    onChange = { onToggleApp(app.id, it) },
                    title = listNameRes(app.id)?.let { stringResource(it) } ?: app.id,
                )
            }
        }
    }
}

package com.ghadd.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.GroupLabel
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.SummaryBox
import com.ghadd.app.ui.common.categoryDescriptionRes
import com.ghadd.app.ui.common.categoryNameRes
import com.ghadd.app.ui.common.formatListDate
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.listNameRes
import com.ghadd.app.ui.common.listOptionRes
import com.ghadd.app.ui.common.uiLocale
import java.text.NumberFormat

@Composable
fun ListsScreen(
    viewModel: ListsViewModel,
    onBack: () -> Unit,
    onOpenSources: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    ListsContent(
        state,
        onBack,
        ListsActions(
            toggleCategory = viewModel::toggleCategory,
            chooseOption = viewModel::chooseOption,
            toggleList = viewModel::toggleList,
            toggleApp = viewModel::toggleApp,
            update = viewModel::updateNow,
            openSources = onOpenSources,
        ),
    )
}

/** What the block-list screen can do. */
class ListsActions(
    val toggleCategory: (String, Boolean) -> Unit = { _, _ -> },
    val chooseOption: (String, String) -> Unit = { _, _ -> },
    val toggleList: (String, Boolean) -> Unit = { _, _ -> },
    val toggleApp: (String, Boolean) -> Unit = { _, _ -> },
    val update: () -> Unit = {},
    val openSources: () -> Unit = {},
)

/**
 * Block lists and apps (decision 0045): one row per category with one plain line on what it blocks
 * (item 10), then "Block single apps" with what it does and the reopen hint (item 6). Sources,
 * counts and licenses sit behind "Sources and licenses".
 */
@Composable
fun ListsContent(
    state: ListsUiState,
    onBack: () -> Unit,
    actions: ListsActions,
) {
    var options by rememberSaveable { mutableStateOf<String?>(null) }
    ScreenScaffold(stringResource(R.string.lists_title), stringResource(R.string.navigate_up), onBack) {
        SummaryBox(stringResource(R.string.lists_safe_search))
        if (state.firstRun) Body(stringResource(R.string.lists_first_run))
        if (state.groups.isNotEmpty() || state.observe.isNotEmpty()) {
            GroupLabel(stringResource(R.string.lists_group_sites))
            GroupCard {
                state.groups.forEachIndexed { index, group ->
                    if (index > 0) RowDivider()
                    CategoryRow(
                        title = categoryNameRes(group.category)?.let { stringResource(it) } ?: group.category,
                        description = categoryDescriptionRes(group.category)?.let { stringResource(it) },
                        option = group.selected?.takeIf { group.hasOptions }?.let { optionName(it.id) },
                        checked = group.enabled,
                        onCheckedChange = { actions.toggleCategory(group.category, it) },
                        onOpenOptions = if (group.hasOptions) ({ options = group.category }) else null,
                    )
                }
                state.observe.forEach { item ->
                    if (state.groups.isNotEmpty()) RowDivider()
                    CategoryRow(
                        title = stringResource(R.string.category_observe),
                        description = stringResource(R.string.category_observe_desc),
                        option = null,
                        checked = item.enabled,
                        onCheckedChange = { actions.toggleList(item.id, it) },
                        onOpenOptions = null,
                    )
                }
            }
        }
        if (state.apps.isNotEmpty()) {
            GroupLabel(stringResource(R.string.lists_apps_title))
            GroupCard {
                Column(Modifier.padding(vertical = 10.dp)) {
                    Text(stringResource(R.string.lists_apps_body), style = MaterialTheme.typography.bodyMedium)
                    Hint(stringResource(R.string.app_block_reopen_hint), Modifier.padding(top = 4.dp))
                }
                state.apps.forEach { app ->
                    RowDivider()
                    CategoryRow(
                        title = listNameRes(app.id)?.let { stringResource(it) } ?: app.id,
                        description = if (app.enabled) stringResource(R.string.lists_app_blocked) else null,
                        option = null,
                        checked = app.enabled,
                        onCheckedChange = { actions.toggleApp(app.id, it) },
                        onOpenOptions = null,
                    )
                }
            }
        }
        GroupCard(Modifier.padding(top = 8.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier
                        .weight(1f)
                        .clickable(role = Role.Button, onClick = actions.openSources)
                        .padding(vertical = 10.dp),
                ) {
                    Text(stringResource(R.string.lists_sources), style = MaterialTheme.typography.bodyLarge)
                    Hint(
                        when {
                            state.refreshing -> stringResource(R.string.lists_refreshing)
                            state.refreshFailed -> stringResource(R.string.lists_update_failed)
                            else ->
                                state.generatedAt?.let { date ->
                                    stringResource(R.string.lists_updated_short, isolate(formatListDate(date, uiLocale())))
                                }
                                    ?: stringResource(R.string.settings_lists_not_downloaded)
                        },
                    )
                }
                TextButton(onClick = actions.update, enabled = !state.refreshing) {
                    Text(stringResource(R.string.action_update_now), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    val shown = options?.let { c -> state.groups.firstOrNull { it.category == c } }
    if (shown != null) {
        OptionsDialog(shown, onChoose = { id -> actions.chooseOption(shown.category, id) }, onDismiss = { options = null })
    }
}

/**
 * A category or app with its switch. The switch and the text are one control for TalkBack. With
 * [onOpenOptions], tapping the text opens the category's stronger option instead.
 */
@Composable
private fun CategoryRow(
    title: String,
    description: String?,
    option: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onOpenOptions: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .then(
                if (onOpenOptions == null) {
                    Modifier.toggleable(value = checked, onValueChange = onCheckedChange, role = Role.Switch)
                } else {
                    Modifier
                },
            ).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .then(if (onOpenOptions != null) Modifier.clickable(role = Role.Button, onClick = onOpenOptions) else Modifier),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (description != null) Hint(description)
            if (option != null) Text(option, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.width(12.dp))
        if (onOpenOptions == null) {
            Switch(checked = checked, onCheckedChange = null)
        } else {
            Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.semantics(mergeDescendants = true) {})
        }
    }
}

@Composable
private fun optionName(id: String): String =
    listOptionRes(id)?.let { stringResource(it.first) } ?: listNameRes(id)?.let { stringResource(it) } ?: id

/** The lists of one category to pick from, such as the short or the full gambling list. */
@Composable
private fun OptionsDialog(
    group: ListGroup,
    onChoose: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val name = categoryNameRes(group.category)?.let { stringResource(it) } ?: group.category
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(Modifier.selectableGroup()) {
                Hint(stringResource(R.string.lists_option_desc, name))
                group.items.forEach { item ->
                    RadioRow(
                        selected = item.enabled,
                        onSelect = {
                            onChoose(item.id)
                            onDismiss()
                        },
                        title = optionName(item.id),
                        description = listOptionRes(item.id)?.second?.let { stringResource(it) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** "Sources and licenses": each list with its source, size and license (decision 0010). */
@Composable
fun ListSourcesScreen(
    viewModel: ListsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ScreenScaffold(stringResource(R.string.lists_sources), stringResource(R.string.navigate_up), onBack) {
        Hint(stringResource(R.string.lists_sources_body))
        if (state.firstRun) Body(stringResource(R.string.lists_first_run))
        (state.groups.flatMap { it.items } + state.observe).forEach { item ->
            SectionTitle(listNameRes(item.id)?.let { stringResource(it) } ?: item.id)
            Hint(
                pluralStringResource(
                    R.plurals.lists_domains_count,
                    item.count.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    NumberFormat.getIntegerInstance(uiLocale()).format(item.count),
                ),
            )
            Hint(stringResource(R.string.lists_license, isolate(item.license)))
            Hint(isolate(item.attribution))
        }
    }
}

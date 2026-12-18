package com.ghadd.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.NavRow

const val RESET_SHIELD_TAG = "settings_reset_shield"
const val RESET_FILTER_TAG = "settings_reset_filter"
const val RESET_LISTS_TAG = "settings_reset_lists"
const val RESET_CONFIRM_TAG = "settings_reset_confirm"

/** A part of Ghadd whose settings go back to their defaults on their own (decision 0054). */
enum class ResetPart(
    @StringRes val row: Int,
    @StringRes val title: Int,
    @StringRes val body: Int,
    @StringRes val lists: Int,
    val tag: String,
) {
    SHIELD(
        R.string.reset_shield_row,
        R.string.reset_shield_title,
        R.string.reset_shield_body,
        R.string.reset_shield_lists,
        RESET_SHIELD_TAG,
    ),
    SITE_FILTER(
        R.string.reset_filter_row,
        R.string.reset_filter_title,
        R.string.reset_filter_body,
        R.string.reset_filter_lists,
        RESET_FILTER_TAG,
    ),
}

/** The last row of a Settings group. It asks first, then calls [onReset] with "Also clear my lists". */
@Composable
internal fun ResetRow(
    part: ResetPart,
    onReset: (clearLists: Boolean) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    NavRow(stringResource(part.row), null, onClick = { open = true }, modifier = Modifier.testTag(part.tag))
    if (open) {
        ResetDialog(
            part,
            onReset = { clearLists ->
                open = false
                onReset(clearLists)
            },
            onDismiss = { open = false },
        )
    }
}

/** Says what goes back to its defaults. "Also clear my lists" starts unchecked. */
@Composable
private fun ResetDialog(
    part: ResetPart,
    onReset: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var clearLists by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(part.title)) },
        text = {
            Column {
                Text(stringResource(part.body))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .heightIn(min = MinTouchTarget)
                        .toggleable(value = clearLists, role = Role.Checkbox, onValueChange = { clearLists = it })
                        .testTag(RESET_LISTS_TAG),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = clearLists, onCheckedChange = null)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(stringResource(R.string.reset_lists))
                        Hint(stringResource(part.lists))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onReset(clearLists) }, modifier = Modifier.testTag(RESET_CONFIRM_TAG)) {
                Text(stringResource(R.string.reset_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

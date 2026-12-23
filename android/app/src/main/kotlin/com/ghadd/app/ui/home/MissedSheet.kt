package com.ghadd.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.settings.SENSITIVITY_NAMES
import com.ghadd.app.ui.settings.SENSITIVITY_STOPS

const val MISSED_SHEET_TAG = "missed_sheet"

/**
 * "Someone was missed?": two ways to hide more. The sheet stays open, so it shows what changed.
 * With [canReport], a link saves the last minute as a report and opens Reports (decision 0046).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MissedSheet(
    state: HomeUiState,
    actions: HomeActions,
    canReport: Boolean,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) { actions.checkCanReport() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 20.dp)
                .testTag(MISSED_SHEET_TAG),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.missed_link),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            GroupCard {
                Fix(stringResource(R.string.safety_check), stringResource(R.string.missed_safety_desc)) {
                    if (state.safetyCheckFirst) {
                        Done(stringResource(R.string.missed_safety_on))
                    } else {
                        val description = stringResource(R.string.missed_safety_turn_on_desc)
                        FixButton(
                            stringResource(R.string.action_turn_on),
                            actions.turnOnSafetyCheckFirst,
                            Modifier.semantics { contentDescription = description },
                        )
                    }
                }
                RowDivider()
                Fix(stringResource(R.string.settings_sensitivity), stringResource(R.string.settings_sensitivity_hint)) {
                    Done(stringResource(R.string.missed_now, stringResource(SENSITIVITY_NAMES[state.sensitivityStop])))
                    if (state.sensitivityStop == SENSITIVITY_STOPS.lastIndex) {
                        Hint(stringResource(R.string.missed_strongest))
                    } else {
                        FixButton(stringResource(R.string.settings_sensitivity_more), actions.hideMore)
                    }
                }
            }
            if (canReport) {
                TextButton(
                    onClick = {
                        onDismiss()
                        actions.sendReport()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.missed_report)) }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.missed_close)) }
        }
    }
}

@Composable
private fun Fix(
    title: String,
    line: String,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() },
        )
        Hint(line)
        content()
    }
}

@Composable
private fun Done(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun FixButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = MinTouchTarget)) { Text(text) }
}

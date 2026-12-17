package com.ghadd.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SummaryBox
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.theme.statusColors

const val DNS_ADDRESS_TAG = "dns_server_address"
const val DNS_SAVE_TAG = "dns_server_save"

/**
 * "DNS server" (decision 0048): the default servers, or the user's own DNS-over-HTTPS server. The
 * top line says which server Ghadd uses now. A failing server gets a calm grey note, not amber:
 * the filter itself still works.
 */
@Composable
fun DnsServerScreen(
    viewModel: DnsServerViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ScreenScaffold(stringResource(R.string.settings_dns), stringResource(R.string.navigate_up), onBack) {
        if (!state.loaded) {
            Hint(stringResource(R.string.settings_loading))
            return@ScreenScaffold
        }
        InUse(state)
        Hint(stringResource(R.string.dns_intro))
        GroupCard {
            Column(Modifier.selectableGroup()) {
                RadioRow(
                    selected = !state.ownSelected,
                    onSelect = viewModel::selectDefault,
                    title = stringResource(R.string.dns_default),
                    description = stringResource(R.string.dns_default_desc),
                )
                RowDivider()
                RadioRow(
                    selected = state.ownSelected,
                    onSelect = viewModel::selectOwn,
                    title = stringResource(R.string.dns_own),
                    description = stringResource(R.string.dns_own_desc),
                )
            }
            if (state.ownSelected) OwnServer(state, viewModel)
        }
    }
}

/** The server Ghadd uses now. */
@Composable
private fun InUse(state: DnsServerUiState) {
    val host = state.savedHost
    when {
        host == null -> SummaryBox(stringResource(R.string.dns_in_use_default))
        state.failing ->
            InfoCard(
                stringResource(R.string.dns_failing_title),
                stringResource(R.string.dns_failing_body, isolate(host)),
                container = statusColors.offSoft,
                content = MaterialTheme.colorScheme.onSurface,
            )
        else -> SummaryBox(stringResource(R.string.dns_in_use_own, isolate(host)))
    }
}

@Composable
private fun OwnServer(
    state: DnsServerUiState,
    viewModel: DnsServerViewModel,
) {
    Column(Modifier.padding(top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A web address reads left to right, also in Arabic.
        val ltr = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
        OutlinedTextField(
            value = state.draft,
            onValueChange = viewModel::setDraft,
            label = { Text(stringResource(R.string.dns_address_label)) },
            placeholder = { Text(stringResource(R.string.dns_address_example), style = ltr) },
            textStyle = ltr,
            singleLine = true,
            enabled = !state.checking,
            isError = state.error != null,
            keyboardOptions =
                KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done,
                ),
            keyboardActions = KeyboardActions(onDone = { viewModel.checkAndSave() }),
            modifier = Modifier.fillMaxWidth().testTag(DNS_ADDRESS_TAG),
        )
        Hint(stringResource(R.string.dns_own_privacy))
        state.error?.let { error ->
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(error.message()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Hint(stringResource(R.string.dns_kept))
            }
        }
        if (state.justSaved) {
            Text(
                stringResource(R.string.dns_saved),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(
            onClick = viewModel::checkAndSave,
            enabled = !state.checking,
            modifier = Modifier.heightIn(min = MinTouchTarget).testTag(DNS_SAVE_TAG),
        ) {
            if (state.checking) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.dns_checking))
            } else {
                Text(stringResource(R.string.dns_check_save))
            }
        }
    }
}

@StringRes
private fun DnsServerError.message(): Int =
    when (this) {
        DnsServerError.EMPTY -> R.string.dns_error_empty
        DnsServerError.NOT_HTTPS -> R.string.dns_error_https
        DnsServerError.BAD_HOST -> R.string.dns_error_host
        DnsServerError.BAD_PORT -> R.string.dns_error_port
        DnsServerError.NO_PATH -> R.string.dns_error_path
        DnsServerError.INVALID -> R.string.dns_error_invalid
        DnsServerError.NO_ANSWER -> R.string.dns_error_no_answer
        DnsServerError.NOT_DNS -> R.string.dns_error_not_dns
        DnsServerError.REFUSED -> R.string.dns_error_refused
    }

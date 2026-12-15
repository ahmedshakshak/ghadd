package com.ghadd.app.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.formatListDate
import com.ghadd.app.ui.common.label
import com.ghadd.app.ui.common.openAccessibilitySettings
import com.ghadd.app.ui.common.openNetworkSettings
import com.ghadd.app.ui.common.rememberVpnPermissionRequester

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val requestVpn = rememberVpnPermissionRequester { granted -> if (granted) viewModel.startProtection() }
    HomeContent(
        state = state,
        onStop = viewModel::stopProtection,
        onResume = viewModel::resumeProtection,
        onStart = requestVpn,
        onUpdateLists = viewModel::updateListsNow,
        onOpenSettings = onOpenSettings,
        onOpenAccessibility = { context.openAccessibilitySettings() },
        onOpenNetwork = { context.openNetworkSettings() },
    )
}

@Composable
fun HomeContent(
    state: HomeUiState,
    onStop: () -> Unit,
    onResume: () -> Unit,
    onStart: () -> Unit,
    onUpdateLists: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenNetwork: () -> Unit,
) {
    ScreenScaffold(
        title = stringResource(R.string.home_title),
        backLabel = stringResource(R.string.action_back),
        onBack = null,
        actions = { TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.home_open_settings)) } },
    ) {
        if (HomeWarning.OTHER_VPN in state.warnings) {
            InfoCard(stringResource(R.string.warn_other_vpn_title), stringResource(R.string.warn_other_vpn_body))
        }
        if (HomeWarning.NO_LISTS in state.warnings) {
            InfoCard(stringResource(R.string.warn_no_lists_title), stringResource(R.string.warn_no_lists_body))
        }
        if (HomeWarning.PRIVATE_DNS in state.warnings) {
            InfoCard(
                stringResource(R.string.warn_private_dns_title),
                state.vpnDetails.privateDnsHostname
                    ?.let { stringResource(R.string.warn_private_dns_body_host, it) }
                    ?: stringResource(R.string.warn_private_dns_body),
                action = { TextButton(onClick = onOpenNetwork) { Text(stringResource(R.string.warn_private_dns_action)) } },
            )
        }
        if (HomeWarning.OLD_ANDROID in state.warnings) {
            InfoCard(stringResource(R.string.warn_old_android_title), stringResource(R.string.warn_old_android_body))
        }
        StatusCard(state)
        val running = state.vpnState == VpnState.RUNNING || state.vpnState == VpnState.STARTING
        if (state.vpnState == VpnState.PAUSED) {
            Button(onClick = onResume, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_resume)) }
            OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_stop)) }
        } else if (running) {
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_stop)) }
        } else {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_start)) }
        }
        OutlinedButton(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_accessibility_settings))
        }
        if (!state.shieldEnabled) Hint(stringResource(R.string.home_shield_off_hint))
        SectionTitle(stringResource(R.string.lists_title))
        ListsStatus(state, onUpdateLists)
    }
}

@Composable
private fun StatusCard(state: HomeUiState) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_status_title), style = MaterialTheme.typography.titleMedium)
            StatusLine(stringResource(R.string.home_filter), vpnText(state))
            StatusLine(
                stringResource(R.string.home_shield),
                stringResource(if (state.shieldEnabled) R.string.status_on else R.string.status_off),
            )
            state.settings?.let { s ->
                Body(stringResource(R.string.home_mode, stringResource(s.shieldMode.label())))
                Body(stringResource(R.string.home_target, stringResource(HideChoice.of(s).label())))
            }
        }
    }
}

@Composable
private fun StatusLine(
    name: String,
    value: String,
) {
    Column {
        Text(name, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun ListsStatus(
    state: HomeUiState,
    onUpdate: () -> Unit,
) {
    Body(
        state.listsGeneratedAt?.let { stringResource(R.string.home_lists_updated, formatListDate(it)) }
            ?: stringResource(R.string.home_lists_never),
    )
    if (state.refreshFailed) Hint(stringResource(R.string.home_lists_failed))
    OutlinedButton(onClick = onUpdate, enabled = !state.refreshing) {
        Text(stringResource(if (state.refreshing) R.string.lists_refreshing else R.string.action_update_now))
    }
}

@Composable
private fun vpnText(state: HomeUiState): String {
    val until = state.vpnDetails.pausedUntilMillis
    if (state.vpnState == VpnState.PAUSED && until != null) {
        return stringResource(R.string.home_vpn_paused_until, formatClockTime(until))
    }
    return stringResource(vpnLabel(state.vpnState))
}

@StringRes
private fun vpnLabel(state: VpnState): Int =
    when (state) {
        VpnState.RUNNING -> R.string.home_vpn_running
        VpnState.STOPPED -> R.string.home_vpn_stopped
        VpnState.STARTING -> R.string.home_vpn_starting
        VpnState.PAUSED -> R.string.home_vpn_paused
        VpnState.REPLACED -> R.string.home_vpn_replaced
    }

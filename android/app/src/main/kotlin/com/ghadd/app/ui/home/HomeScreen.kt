package com.ghadd.app.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGateHost
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.formatListDate
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.label
import com.ghadd.app.ui.common.openAccessibilitySettings
import com.ghadd.app.ui.common.openNetworkSettings
import com.ghadd.app.ui.common.openVpnSettings
import com.ghadd.app.ui.common.rememberVpnPermissionRequester
import com.ghadd.feature.shield.ShieldState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Home. Start and "Accessibility settings" pass through the disclosures first (decision 0040).
 * [askVpnPermission] and [openAccessibilitySettings] run the system steps; tests replace them.
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenSettings: () -> Unit,
    askVpnPermission: () -> Unit = rememberVpnPermissionRequester { granted -> if (granted) viewModel.startProtection() },
    openAccessibilitySettings: () -> Unit = LocalContext.current.let { context -> { context.openAccessibilitySettings() } },
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    DisclosureGateHost(
        viewModel.disclosures,
        onStep = { step ->
            when (step) {
                Disclosure.VPN -> askVpnPermission()
                Disclosure.SHIELD -> openAccessibilitySettings()
            }
        },
    ) {
        HomeContent(
            state = state,
            onStop = viewModel::stopProtection,
            onResume = viewModel::resumeProtection,
            onStart = viewModel::requestStart,
            onUpdateLists = viewModel::updateListsNow,
            onOpenSettings = onOpenSettings,
            onOpenAccessibility = viewModel::requestShieldSettings,
            onOpenNetwork = { context.openNetworkSettings() },
            onOpenVpnSettings = { context.openVpnSettings() },
            shieldActions =
                ShieldActions(
                    pause = viewModel::pauseShield,
                    resume = viewModel::resumeShield,
                    allowLastApp = viewModel::setLastAppAllowed,
                    reportWrongCover = viewModel::reportWrongCover,
                ),
        )
    }
}

/** What the shield part of Home can do. */
class ShieldActions(
    val pause: (Duration?) -> Unit = {},
    val resume: () -> Unit = {},
    /** True adds the last app to the allowlist; false takes it off again. */
    val allowLastApp: (Boolean) -> Unit = {},
    /** "This was wrong" for the last app (decision 0036). */
    val reportWrongCover: () -> Unit = {},
)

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
    shieldActions: ShieldActions = ShieldActions(),
    onOpenVpnSettings: () -> Unit = {},
) {
    ScreenScaffold(
        title = stringResource(R.string.home_title),
        backLabel = stringResource(R.string.action_back),
        onBack = null,
        actions = { TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.home_open_settings)) } },
    ) {
        if (HomeWarning.FILTER_STOPPED in state.warnings) {
            InfoCard(
                stringResource(R.string.warn_filter_stopped_title),
                stringResource(R.string.warn_filter_stopped_body),
                action = { TextButton(onClick = onOpenVpnSettings) { Text(stringResource(R.string.action_vpn_settings)) } },
            )
        }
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
                    ?.let { stringResource(R.string.warn_private_dns_body_host, isolate(it)) }
                    ?: stringResource(R.string.warn_private_dns_body),
                action = { TextButton(onClick = onOpenNetwork) { Text(stringResource(R.string.warn_private_dns_action)) } },
            )
        }
        if (HomeWarning.OLD_ANDROID in state.warnings) {
            InfoCard(stringResource(R.string.warn_old_android_title), stringResource(R.string.warn_old_android_body))
        }
        if (state.shield == ShieldState.ModelsMissing) {
            InfoCard(stringResource(R.string.warn_models_missing_title), stringResource(R.string.warn_models_missing_body))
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
        if (state.suggestAlwaysOn) {
            Hint(stringResource(R.string.home_always_on_hint))
            TextButton(onClick = onOpenVpnSettings) { Text(stringResource(R.string.action_vpn_settings)) }
        }
        SectionTitle(stringResource(R.string.home_shield))
        ShieldControls(state, shieldActions)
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
            Text(
                stringResource(R.string.home_status_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            StatusLine(stringResource(R.string.home_filter), vpnText(state))
            StatusLine(stringResource(R.string.home_shield), shieldText(state.shield))
            state.settings?.let { s ->
                Body(stringResource(R.string.home_mode, stringResource(s.shieldMode.label())))
                Body(stringResource(R.string.home_target, stringResource(HideChoice.of(s).label())))
            }
        }
    }
}

/** Pause or resume, the note on what a pause cannot do, and "allow this app". */
@Composable
private fun ShieldControls(
    state: HomeUiState,
    actions: ShieldActions,
) {
    if (!state.shieldEnabled) return
    if (state.shield is ShieldState.PausedByUser) {
        Button(onClick = actions.resume, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.home_shield_resume)) }
    } else {
        var menu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.home_shield_pause))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                PAUSE_CHOICES.forEach { (label, duration) ->
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            menu = false
                            actions.pause(duration)
                        },
                    )
                }
            }
        }
    }
    Hint(stringResource(R.string.home_shield_pause_hint))
    val app = state.lastApp ?: return
    WrongCoverFeedback(app, state.lastAppAllowed, actions.reportWrongCover)
    if (state.lastAppAllowed) {
        Hint(stringResource(R.string.home_shield_app_allowed, isolate(app.label)))
        TextButton(onClick = { actions.allowLastApp(false) }) { Text(stringResource(R.string.action_undo)) }
    } else {
        OutlinedButton(onClick = { actions.allowLastApp(true) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_shield_allow_app, isolate(app.label)))
        }
    }
}

private val PAUSE_CHOICES: List<Pair<Int, Duration?>> =
    listOf(
        R.string.home_shield_pause_15 to 15.minutes,
        R.string.home_shield_pause_60 to 1.hours,
        R.string.home_shield_pause_manual to null,
    )

@Composable
private fun shieldText(shield: ShieldState): String =
    when (shield) {
        ShieldState.Disabled -> stringResource(R.string.status_off)
        // Paused here means our own app is in front, or the screen is off: the shield is on.
        ShieldState.Paused -> stringResource(R.string.status_on)
        is ShieldState.Running -> stringResource(if (shield.modelsReady) R.string.status_on else R.string.home_shield_loading)
        ShieldState.ModelsMissing -> stringResource(R.string.home_shield_no_models)
        is ShieldState.PausedByUser ->
            shield.untilMillis?.let { stringResource(R.string.home_shield_paused_until, formatClockTime(it)) }
                ?: stringResource(R.string.home_shield_paused_manual)
    }

@Composable
private fun StatusLine(
    name: String,
    value: String,
) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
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

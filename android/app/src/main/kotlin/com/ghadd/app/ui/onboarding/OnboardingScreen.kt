package com.ghadd.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.BulletList
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.label

fun stepTag(step: OnboardingStep) = "onboarding_${step.name.lowercase()}"

/**
 * The onboarding flow. [requestVpnPermission] must call `OnboardingViewModel.onVpnPermissionResult`
 * after the system prompt. [openAccessibilitySettings] opens Android's accessibility settings.
 */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    requestVpnPermission: () -> Unit,
    openAccessibilitySettings: () -> Unit,
    onFinished: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(state.finished) { if (state.finished) onFinished() }
    BackHandler(enabled = state.step != OnboardingStep.WELCOME && state.step != OnboardingStep.DONE) { viewModel.back() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(16.dp)) {
            val steps = OnboardingStep.entries
            Hint(stringResource(R.string.onb_step_format, state.step.ordinal + 1, steps.size))
            LinearProgressIndicator(
                progress = { (state.step.ordinal + 1f) / steps.size },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            )
            // One scroll state per step: a new step opens at its top, not where the last one ended.
            val scroll = key(state.step) { rememberScrollState() }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .testTag(stepTag(state.step)),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StepContent(state, viewModel)
            }
            StepButtons(state, viewModel, requestVpnPermission, openAccessibilitySettings)
        }
    }
}

@Composable
private fun StepTitle(
    @StringRes id: Int,
) {
    Text(stringResource(id), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun StepContent(
    state: OnboardingUiState,
    viewModel: OnboardingViewModel,
) {
    when (state.step) {
        OnboardingStep.WELCOME -> {
            StepTitle(R.string.onb_welcome_title)
            Body(stringResource(R.string.onb_welcome_body))
            BulletList(
                listOf(
                    stringResource(R.string.onb_welcome_point_1),
                    stringResource(R.string.onb_welcome_point_2),
                    stringResource(R.string.onb_welcome_point_3),
                ),
            )
        }
        OnboardingStep.VPN_DISCLOSURE -> {
            StepTitle(R.string.disc_vpn_title)
            Body(stringResource(R.string.disc_vpn_intro))
            BulletList(
                listOf(
                    R.string.disc_vpn_1,
                    R.string.disc_vpn_2,
                    R.string.disc_vpn_3,
                    R.string.disc_vpn_4,
                    R.string.disc_vpn_5,
                    R.string.disc_vpn_6,
                    R.string.disc_vpn_7,
                ).map { stringResource(it) },
            )
        }
        OnboardingStep.SHIELD_DISCLOSURE -> {
            StepTitle(R.string.disc_shield_title)
            Body(stringResource(R.string.disc_shield_intro))
            BulletList(
                listOf(
                    R.string.disc_shield_1,
                    R.string.disc_shield_2,
                    R.string.disc_shield_3,
                    R.string.disc_shield_4,
                    R.string.disc_shield_5,
                    R.string.disc_shield_6,
                    R.string.disc_shield_7,
                    R.string.disc_shield_8,
                ).map { stringResource(it) },
            )
        }
        OnboardingStep.TARGET -> {
            StepTitle(R.string.onb_target_title)
            Body(stringResource(R.string.onb_target_body))
            HideChoice.entries.forEach { choice ->
                RadioRow(
                    selected = state.choice == choice,
                    onSelect = { viewModel.selectChoice(choice) },
                    title = stringResource(choice.label()),
                )
            }
        }
        OnboardingStep.VPN_START -> {
            StepTitle(R.string.onb_vpn_title)
            Body(stringResource(R.string.onb_vpn_body))
            if (state.vpnPermissionDenied) Body(stringResource(R.string.vpn_permission_failed))
            if (state.vpnState == VpnState.RUNNING) Body(stringResource(R.string.onb_vpn_running))
        }
        OnboardingStep.SHIELD_ENABLE -> {
            StepTitle(R.string.onb_shield_title)
            Body(stringResource(R.string.onb_shield_body))
            Hint(stringResource(R.string.onb_shield_restricted))
            Body(stringResource(if (state.shieldEnabled) R.string.onb_shield_enabled else R.string.onb_shield_waiting))
        }
        OnboardingStep.DONE -> {
            StepTitle(R.string.onb_done_title)
            Body(stringResource(R.string.onb_done_body))
            val on = stringResource(R.string.status_on)
            val off = stringResource(R.string.status_off)
            Body(stringResource(R.string.onb_done_vpn, if (state.vpnState == VpnState.RUNNING) on else off))
            Body(stringResource(R.string.onb_done_shield, if (state.shieldEnabled) on else off))
            if (state.vpnState != VpnState.RUNNING || !state.shieldEnabled) Hint(stringResource(R.string.onb_done_later))
        }
    }
}

@Composable
private fun StepButtons(
    state: OnboardingUiState,
    viewModel: OnboardingViewModel,
    requestVpnPermission: () -> Unit,
    openAccessibilitySettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (state.step) {
            OnboardingStep.WELCOME -> PrimaryButton(R.string.action_continue, viewModel::next)
            OnboardingStep.VPN_DISCLOSURE -> {
                PrimaryButton(R.string.action_agree, viewModel::agreeVpnDisclosure)
                TextButton(onClick = viewModel::declineVpnDisclosure, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_not_now))
                }
            }
            OnboardingStep.SHIELD_DISCLOSURE -> {
                PrimaryButton(R.string.action_agree, viewModel::agreeShieldDisclosure)
                TextButton(onClick = viewModel::declineShieldDisclosure, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_not_now))
                }
            }
            OnboardingStep.TARGET -> PrimaryButton(R.string.action_continue, viewModel::next, enabled = state.choice != null)
            OnboardingStep.VPN_START -> {
                PrimaryButton(R.string.onb_vpn_start, requestVpnPermission)
                SkipButton(viewModel::next)
            }
            OnboardingStep.SHIELD_ENABLE -> {
                PrimaryButton(R.string.action_accessibility_settings, openAccessibilitySettings)
                SkipButton(viewModel::next)
            }
            OnboardingStep.DONE -> PrimaryButton(R.string.action_open_app, viewModel::finish)
        }
        if (state.step != OnboardingStep.WELCOME && state.step != OnboardingStep.DONE) {
            OutlinedButton(onClick = viewModel::back, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_back))
            }
        }
    }
}

@Composable
private fun PrimaryButton(
    @StringRes label: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
}

@Composable
private fun SkipButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_skip)) }
}

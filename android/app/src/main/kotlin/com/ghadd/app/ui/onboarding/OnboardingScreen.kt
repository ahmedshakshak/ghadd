package com.ghadd.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureBody
import com.ghadd.app.ui.common.DisclosureButtons
import com.ghadd.app.ui.common.Emblem
import com.ghadd.app.ui.common.EmblemTone
import com.ghadd.app.ui.common.GhaddIcons
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.Logo
import com.ghadd.app.ui.common.OptionCard
import com.ghadd.app.ui.common.PageDots
import com.ghadd.app.ui.common.Segmented
import com.ghadd.app.ui.common.StepPage
import com.ghadd.app.ui.common.description
import com.ghadd.app.ui.common.label
import com.ghadd.app.ui.common.onLabel
import com.ghadd.app.ui.common.titleRes
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.theme.statusColors

fun stepTag(step: OnboardingStep) = "onboarding_${step.name.lowercase()}"

private const val STEPS = 4

/**
 * First run (decision 0045). [requestVpnPermission] asks for notifications, then the VPN, and must
 * call `OnboardingViewModel.onVpnPermissionResult`. [openAccessibilitySettings] opens Android's
 * accessibility settings. Both run only after the matching Agree, through the disclosure gate.
 */
@Composable
fun OnboardingScreen(
    viewModel: OnboardingViewModel,
    requestVpnPermission: () -> Unit,
    openAccessibilitySettings: () -> Unit,
    onFinished: () -> Unit,
    onOpenKeepRunning: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val language by viewModel.language.collectAsState()
    LaunchedEffect(state.finished) { if (state.finished) onFinished() }
    val vpn by rememberUpdatedState(requestVpnPermission)
    val accessibility by rememberUpdatedState(openAccessibilitySettings)
    LaunchedEffect(viewModel) {
        viewModel.disclosures.steps.collect { step ->
            when (step) {
                Disclosure.VPN -> vpn()
                Disclosure.SHIELD -> accessibility()
            }
        }
    }
    BackHandler(enabled = state.step == OnboardingStep.FILTER || state.step == OnboardingStep.SHIELD) { viewModel.back() }

    when (state.step) {
        OnboardingStep.WELCOME -> WelcomePage(state, language, viewModel)
        OnboardingStep.FILTER -> DisclosurePage(Disclosure.VPN, 2, viewModel::back, viewModel::agreeFilter, viewModel::declineFilter)
        OnboardingStep.SHIELD -> ShieldPage(state, viewModel)
        OnboardingStep.DONE -> DonePage(state, viewModel.brand, viewModel, onOpenKeepRunning)
    }
}

@Composable
private fun WelcomePage(
    state: OnboardingUiState,
    language: AppLanguage,
    viewModel: OnboardingViewModel,
) {
    val shown = if (language == AppLanguage.SYSTEM) AppLanguage.shownFor(LocalConfiguration.current.locales[0].language) else language
    StepPage(
        title = stringResource(R.string.onb_welcome_title),
        bodyTag = stepTag(OnboardingStep.WELCOME),
        scrollKey = OnboardingStep.WELCOME,
        topBar = {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Logo()
                Spacer(Modifier.weight(1f))
                val label = stringResource(R.string.lang_label)
                Segmented(
                    options = listOf(AppLanguage.ENGLISH, AppLanguage.ARABIC),
                    selected = shown,
                    onSelect = viewModel::setLanguage,
                    label = { stringResource(if (it == AppLanguage.ENGLISH) R.string.lang_english else R.string.lang_arabic) },
                    modifier = Modifier.semantics { contentDescription = label },
                )
            }
        },
        footer = {
            Button(
                onClick = viewModel::next,
                enabled = state.choice != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.action_continue)) }
            PageDots(STEPS, 0)
        },
    ) {
        Text(stringResource(R.string.onb_welcome_body), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.onb_target_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp).semantics { heading() },
        )
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HideChoice.entries.forEach { choice ->
                OptionCard(
                    selected = state.choice == choice,
                    onSelect = { viewModel.selectChoice(choice) },
                    title = stringResource(choice.label()),
                    description = choice.description()?.let { stringResource(it) },
                )
            }
        }
        Hint(stringResource(R.string.onb_target_hint))
        Hint(stringResource(R.string.choice_babies_shown))
    }
}

@Composable
private fun DisclosurePage(
    disclosure: Disclosure,
    number: Int,
    onBack: () -> Unit,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val step = if (disclosure == Disclosure.VPN) OnboardingStep.FILTER else OnboardingStep.SHIELD
    StepPage(
        title = stringResource(disclosure.titleRes()),
        stepLabel = stringResource(R.string.onb_step_format, number, STEPS),
        onBack = onBack,
        bodyTag = stepTag(step),
        scrollKey = step,
        footer = { DisclosureButtons(disclosure, onAgree, onNotNow) },
    ) {
        extra()
        DisclosureBody(disclosure)
    }
}

@Composable
private fun ShieldPage(
    state: OnboardingUiState,
    viewModel: OnboardingViewModel,
) {
    // Back from Android settings without the switch on: say what can block it.
    var returned by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { returned = state.awaitingShield }
    DisclosurePage(Disclosure.SHIELD, 3, viewModel::back, viewModel::agreeShield, viewModel::declineShield) {
        if (returned && state.awaitingShield && !state.shieldEnabled) {
            Text(
                stringResource(R.string.onb_shield_restricted),
                style = MaterialTheme.typography.bodyMedium,
                color = statusColors.amberInk,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(statusColors.amberSoft)
                        .border(1.dp, statusColors.amberLine, RoundedCornerShape(14.dp))
                        .padding(12.dp),
            )
        }
    }
}

@Composable
private fun DonePage(
    state: OnboardingUiState,
    brand: OemBrand,
    viewModel: OnboardingViewModel,
    onOpenKeepRunning: () -> Unit,
) {
    val allOn = state.filterOn && state.shieldEnabled
    StepPage(
        title = null,
        bodyTag = stepTag(OnboardingStep.DONE),
        scrollKey = OnboardingStep.DONE,
        topBar = {},
        footer = {
            if (allOn) {
                Button(onClick = viewModel::finish, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.onb_done_go_home))
                }
            } else {
                OutlinedButton(onClick = viewModel::finish, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.onb_done_go_home))
                }
            }
            PageDots(STEPS, 3)
        },
    ) {
        Emblem(if (allOn) EmblemTone.ON else EmblemTone.ATTENTION, Modifier.align(Alignment.CenterHorizontally).padding(top = 20.dp))
        Text(
            stringResource(if (allOn) R.string.onb_done_on_title else R.string.onb_done_partial_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        Hint(
            stringResource(
                when {
                    allOn -> R.string.onb_done_on_body
                    state.filterOn || state.shieldEnabled -> R.string.onb_done_one_off
                    else -> R.string.onb_done_both_off
                },
            ),
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        val shieldOn = state.choice?.let { stringResource(it.onLabel()) } ?: stringResource(R.string.status_on)
        StatusStat(R.string.home_filter, state.filterOn, stringResource(R.string.status_on)) {
            viewModel.turnOnFromDone(OnboardingStep.FILTER)
        }
        StatusStat(R.string.home_shield, state.shieldEnabled, shieldOn.removeSuffix(".")) {
            viewModel.turnOnFromDone(OnboardingStep.SHIELD)
        }
        Hint(
            stringResource(if (allOn) R.string.onb_done_pause_hint else R.string.onb_done_later_hint),
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        if (state.slipHint) {
            Hint(stringResource(R.string.onb_done_slip_hint), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        if (state.pauseButtonHint) {
            Hint(stringResource(R.string.onb_done_pause_button_hint), Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
        val brandName = brand.displayName()
        if (brandName != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Hint(stringResource(R.string.onb_done_battery, stringResource(brandName)), Modifier.padding(top = 6.dp))
                TextButton(onClick = onOpenKeepRunning) { Text(stringResource(R.string.settings_keep_running)) }
            }
        }
    }
}

/** One part on Done: its name, the truth about it, and "Turn on" when it is not on. */
@Composable
private fun StatusStat(
    @StringRes name: Int,
    on: Boolean,
    onText: String,
    onTurnOn: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(stringResource(name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (on) onText else stringResource(R.string.feature_not_set_up), fontWeight = FontWeight.SemiBold)
        }
        if (on) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    GhaddIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(14.dp),
                )
            }
        } else {
            Button(
                onClick = onTurnOn,
                contentPadding = ButtonDefaults.ContentPadding,
                modifier = Modifier.heightIn(min = 40.dp),
            ) { Text(stringResource(R.string.action_turn_on)) }
        }
    }
}

/** The maker's name for the battery tip, or null on phones that rarely close apps. */
@StringRes
fun OemBrand.displayName(): Int? =
    when (this) {
        OemBrand.XIAOMI -> R.string.brand_xiaomi
        OemBrand.SAMSUNG -> R.string.brand_samsung
        OemBrand.HUAWEI -> R.string.brand_huawei
        OemBrand.OPPO -> R.string.brand_oppo
        OemBrand.VIVO -> R.string.brand_vivo
        OemBrand.ONEPLUS -> R.string.brand_oneplus
        OemBrand.OTHER -> null
    }

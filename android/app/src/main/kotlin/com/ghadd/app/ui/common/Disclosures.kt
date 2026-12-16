package com.ghadd.app.ui.common

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R

@StringRes
fun Disclosure.titleRes(): Int =
    when (this) {
        Disclosure.VPN -> R.string.disc_vpn_title
        Disclosure.SHIELD -> R.string.disc_shield_title
    }

fun disclosureTag(disclosure: Disclosure) = "disclosure_${disclosure.name.lowercase()}"

/** The disclosure text under its title. Onboarding and [DisclosureScreen] show the same words. */
@Composable
fun DisclosureBody(disclosure: Disclosure) {
    val (intro, points) =
        when (disclosure) {
            Disclosure.VPN ->
                R.string.disc_vpn_intro to
                    listOf(
                        R.string.disc_vpn_1,
                        R.string.disc_vpn_2,
                        R.string.disc_vpn_3,
                        R.string.disc_vpn_4,
                        R.string.disc_vpn_5,
                        R.string.disc_vpn_6,
                        R.string.disc_vpn_7,
                    )
            Disclosure.SHIELD ->
                R.string.disc_shield_intro to
                    listOf(
                        R.string.disc_shield_1,
                        R.string.disc_shield_2,
                        R.string.disc_shield_3,
                        R.string.disc_shield_4,
                        R.string.disc_shield_5,
                        R.string.disc_shield_6,
                        R.string.disc_shield_7,
                        R.string.disc_shield_8,
                    )
        }
    Body(stringResource(intro))
    BulletList(points.map { stringResource(it) })
}

/** A disclosure on its own screen, with Agree and Not now. Back means Not now. */
@Composable
fun DisclosureScreen(
    disclosure: Disclosure,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
) {
    BackHandler(onBack = onNotNow)
    ScreenScaffold(
        title = stringResource(disclosure.titleRes()),
        backLabel = stringResource(R.string.action_back),
        onBack = onNotNow,
        modifier = Modifier.testTag(disclosureTag(disclosure)),
    ) {
        DisclosureBody(disclosure)
        Button(onClick = onAgree, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_agree)) }
        TextButton(onClick = onNotNow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_not_now)) }
    }
}

/**
 * Shows [content], or the disclosure [gate] holds. Runs [onStep] for each step the user agreed
 * to; [onStep] opens the system prompt or settings (decision 0040).
 */
@Composable
fun DisclosureGateHost(
    gate: DisclosureGate,
    onStep: (Disclosure) -> Unit,
    content: @Composable () -> Unit,
) {
    val latest by rememberUpdatedState(onStep)
    LaunchedEffect(gate) { gate.steps.collect { latest(it) } }
    val pending by gate.pending.collectAsState()
    when (val shown = pending) {
        null -> content()
        else -> DisclosureScreen(shown, onAgree = gate::agree, onNotNow = gate::decline)
    }
}

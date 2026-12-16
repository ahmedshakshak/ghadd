package com.ghadd.app.ui.common

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ghadd.app.R

@StringRes
fun Disclosure.titleRes(): Int =
    when (this) {
        Disclosure.VPN -> R.string.disc_vpn_title
        Disclosure.SHIELD -> R.string.disc_shield_title
    }

@StringRes
fun Disclosure.agreeRes(): Int =
    when (this) {
        Disclosure.VPN -> R.string.onb_vpn_agree
        Disclosure.SHIELD -> R.string.onb_shield_agree
    }

fun disclosureTag(disclosure: Disclosure) = "disclosure_${disclosure.name.lowercase()}"

/** The disclosure's points under three headings. Each list matches `docs/store/play-disclosures.md`. */
private class DisclosureText(
    @StringRes val summary: Int,
    val does: List<Int>,
    val never: List<Int>,
    val off: List<Int>,
)

private fun Disclosure.text(): DisclosureText =
    when (this) {
        Disclosure.VPN ->
            DisclosureText(
                R.string.disc_vpn_summary,
                listOf(
                    R.string.disc_vpn_does_1,
                    R.string.disc_vpn_does_2,
                    R.string.disc_vpn_does_3,
                    R.string.disc_vpn_does_4,
                    R.string.disc_vpn_does_5,
                ),
                listOf(R.string.disc_vpn_never_1, R.string.disc_vpn_never_2),
                listOf(R.string.disc_vpn_off_1),
            )
        Disclosure.SHIELD ->
            DisclosureText(
                R.string.disc_shield_summary,
                listOf(
                    R.string.disc_shield_does_1,
                    R.string.disc_shield_does_2,
                    R.string.disc_shield_does_3,
                    R.string.disc_shield_does_4,
                    R.string.disc_shield_does_5,
                ),
                listOf(R.string.disc_shield_never_1, R.string.disc_shield_never_2, R.string.disc_shield_never_3),
                listOf(R.string.disc_shield_off_1),
            )
    }

/**
 * Everything under the title: the site filter's summary, or the shield's three pictures, then
 * the points. First run and [DisclosureScreen] show the same words.
 */
@Composable
fun DisclosureBody(disclosure: Disclosure) {
    val text = disclosure.text()
    when (disclosure) {
        Disclosure.VPN -> SummaryBox(stringResource(text.summary))
        Disclosure.SHIELD -> ShieldSteps()
    }
    DisclosureGroup(R.string.disc_heading_does, text.does)
    DisclosureGroup(R.string.disc_heading_never, text.never)
    DisclosureGroup(R.string.disc_heading_off, text.off)
}

@Composable
private fun DisclosureGroup(
    @StringRes heading: Int,
    points: List<Int>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(heading),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        BulletList(points.map { stringResource(it) })
    }
}

/** "Next, Android settings open. Do this:" and three small pictures, before the user leaves the app. */
@Composable
private fun ShieldSteps() {
    Text(stringResource(R.string.onb_shield_next), style = MaterialTheme.typography.bodyMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StepTile(1, R.string.onb_shield_step_1, Modifier.weight(1f)) {
            Box(
                Modifier
                    .width(44.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
        StepTile(2, R.string.onb_shield_step_2, Modifier.weight(1f)) {
            Switch(checked = true, onCheckedChange = null, modifier = Modifier.scale(0.75f))
        }
        StepTile(3, R.string.onb_shield_step_3, Modifier.weight(1f)) {
            Box(
                Modifier
                    .width(56.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(5.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Text(
                    stringResource(R.string.onb_shield_allow),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
    Hint(stringResource(R.string.onb_shield_warning))
}

@Composable
private fun StepTile(
    number: Int,
    @StringRes label: Int,
    modifier: Modifier,
    picture: @Composable () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.background)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) { picture() }
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

/**
 * One first-run style page: a top row with the back arrow and an optional step label, a title,
 * a scrolling body, and a fixed footer. Onboarding and the disclosure gate both use it.
 */
@Composable
fun StepPage(
    modifier: Modifier = Modifier,
    title: String?,
    stepLabel: String? = null,
    onBack: (() -> Unit)? = null,
    topBar: (@Composable () -> Unit)? = null,
    footer: @Composable ColumnScope.() -> Unit,
    bodyTag: String? = null,
    scrollKey: Any? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
            if (topBar != null) {
                topBar()
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) BackButton(stringResource(R.string.action_back), onBack)
                    Spacer(Modifier.weight(1f))
                    if (stepLabel != null) Hint(stepLabel)
                }
            }
            // One scroll state per page: a new page opens at its top, not where the last one ended.
            val scroll = key(scrollKey) { rememberScrollState() }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .then(if (bodyTag != null) Modifier.testTag(bodyTag) else Modifier)
                    .padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (title != null) {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp).semantics { heading() },
                    )
                }
                body()
            }
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                content = footer,
            )
        }
    }
}

/** Agree and Not now, the footer of every disclosure. */
@Composable
fun DisclosureButtons(
    disclosure: Disclosure,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
) {
    Button(onClick = onAgree, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(disclosure.agreeRes())) }
    TextButton(onClick = onNotNow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_not_now)) }
}

/** A disclosure on its own screen, with Agree and Not now. Back means Not now. */
@Composable
fun DisclosureScreen(
    disclosure: Disclosure,
    onAgree: () -> Unit,
    onNotNow: () -> Unit,
) {
    BackHandler(onBack = onNotNow)
    StepPage(
        modifier = Modifier.testTag(disclosureTag(disclosure)),
        title = stringResource(disclosure.titleRes()),
        onBack = onNotNow,
        footer = { DisclosureButtons(disclosure, onAgree, onNotNow) },
    ) {
        DisclosureBody(disclosure)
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

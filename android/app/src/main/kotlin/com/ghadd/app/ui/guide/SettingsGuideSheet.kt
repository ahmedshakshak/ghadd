package com.ghadd.app.ui.guide

import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard

const val SETTINGS_GUIDE_TAG = "settings_guide_sheet"

/** Shows the guide for a topic. Screens get it from [LocalSettingsGuide]. */
fun interface SettingsGuideLauncher {
    fun show(topic: GuideTopic)
}

/** Null outside a [SettingsGuideHost]: the page then opens with no guide. */
val LocalSettingsGuide = staticCompositionLocalOf<SettingsGuideLauncher?> { null }

/**
 * Holds the guide sheet for everything inside it (decision 0052). [open] starts the Android page;
 * tests replace it. The sheet sits in the app theme, so it follows Light, Dark or the phone.
 */
@Composable
fun SettingsGuideHost(
    phone: PhoneInfo = remember { PhoneInfo.current() },
    open: (SystemScreen) -> Unit = LocalContext.current.let { context -> { context.openSystemScreen(it) } },
    content: @Composable () -> Unit,
) {
    var shown by rememberSaveable { mutableStateOf<GuideTopic?>(null) }
    val launcher = remember { SettingsGuideLauncher { shown = it } }
    CompositionLocalProvider(LocalSettingsGuide provides launcher, content = content)
    shown?.let { topic ->
        val guide = settingsGuide(topic, phone)
        SettingsGuideSheet(
            guide,
            onOpenSettings = {
                shown = null
                open(guide.opens)
            },
            onOpenAppInfo = {
                shown = null
                open(SystemScreen.APP_INFO)
            },
            onDismiss = { shown = null },
        )
    }
}

/** Opens the Android page for [topic], with its guide first when a [SettingsGuideHost] is above. */
@Composable
fun rememberSettingsOpener(topic: GuideTopic): () -> Unit {
    val launcher = LocalSettingsGuide.current
    val context = LocalContext.current
    return remember(launcher, context, topic) {
        {
            if (launcher != null) {
                launcher.show(topic)
            } else {
                context.openSystemScreen(settingsGuide(topic, PhoneInfo.current()).opens)
            }
        }
    }
}

/**
 * The guide: what to tap in Android settings, in order, then "Open settings". Not now closes it.
 * Ghadd never draws over Settings itself, so the steps come before the user leaves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsGuideSheet(
    guide: SettingsGuide,
    onOpenSettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 20.dp)
                .testTag(SETTINGS_GUIDE_TAG),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(guide.title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
            Hint(stringResource(R.string.onb_shield_next))
            guide.steps.forEachIndexed { index, step -> StepRow(index + 1, stringResource(step)) }
            Hint(stringResource(R.string.guide_names_hint))
            if (guide.restrictedHelp) RestrictedHelp(onOpenAppInfo)
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.guide_open_settings))
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_not_now)) }
        }
    }
}

@Composable
private fun StepRow(
    number: Int,
    text: String,
    small: Boolean = false,
) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(if (small) 20.dp else 24.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(if (small) 8.dp else 12.dp))
        Text(text, style = if (small) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge)
    }
}

/** Apk builds on Android 13+: how to lift Android's block on the switch, with App info one tap away. */
@Composable
private fun RestrictedHelp(onOpenAppInfo: () -> Unit) {
    InfoCard(
        title = stringResource(R.string.guide_restricted_title),
        body = stringResource(R.string.guide_restricted_body),
    ) {
        listOf(R.string.guide_restricted_step_1, R.string.guide_restricted_step_2, R.string.guide_restricted_step_3)
            .forEachIndexed { index, step -> StepRow(index + 1, stringResource(step), small = true) }
        OutlinedButton(onClick = onOpenAppInfo) { Text(stringResource(R.string.guide_open_app_info)) }
    }
}

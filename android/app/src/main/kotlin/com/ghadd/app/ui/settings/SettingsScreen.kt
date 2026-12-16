package com.ghadd.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.BulletList
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.common.description
import com.ghadd.app.ui.common.label
import com.ghadd.app.ui.common.openVpnSettings
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onOpenLists: () -> Unit,
    onOpenAllowlist: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenActivity: () -> Unit = {},
    onOpenFilterBypass: () -> Unit = {},
    onOpenKeepRunning: () -> Unit = {},
) {
    val settings by viewModel.state.collectAsState()
    val context = LocalContext.current
    ScreenScaffold(stringResource(R.string.settings_title), stringResource(R.string.navigate_up), onBack) {
        val s = settings
        if (s == null) {
            Body(stringResource(R.string.settings_loading))
        } else {
            SectionTitle(stringResource(R.string.settings_section_whom))
            val current = HideChoice.of(s)
            HideChoice.entries.forEach { choice ->
                RadioRow(current == choice, { viewModel.setChoice(choice) }, stringResource(choice.label()))
            }

            SectionTitle(stringResource(R.string.settings_section_mode))
            ShieldMode.entries.forEach { mode ->
                RadioRow(
                    selected = s.shieldMode == mode,
                    onSelect = { viewModel.setShieldMode(mode) },
                    title = stringResource(mode.label()),
                    description = stringResource(mode.description()),
                )
            }

            SectionTitle(stringResource(R.string.settings_section_delay))
            Hint(stringResource(R.string.settings_delay_body))
            CloseButtonDelay.entries.forEach { delay ->
                RadioRow(
                    selected = s.closeButtonDelay == delay,
                    onSelect = { viewModel.setCloseButtonDelay(delay) },
                    title = stringResource(R.string.settings_delay_seconds, delay.seconds),
                )
            }

            SectionTitle(stringResource(R.string.settings_section_protected))
            SwitchRow(
                checked = s.coverProtectedScreens,
                onChange = viewModel::setCoverProtectedScreens,
                title = stringResource(R.string.settings_cover_protected),
                details = listOf(stringResource(R.string.settings_cover_protected_desc)),
            )

            SectionTitle(stringResource(R.string.settings_section_youtube))
            RadioRow(
                s.youTubeRestriction == YouTubeRestriction.MODERATE,
                { viewModel.setYouTube(YouTubeRestriction.MODERATE) },
                stringResource(R.string.settings_youtube_moderate),
                description = stringResource(R.string.settings_youtube_moderate_desc),
            )
            RadioRow(
                s.youTubeRestriction == YouTubeRestriction.STRICT,
                { viewModel.setYouTube(YouTubeRestriction.STRICT) },
                stringResource(R.string.settings_youtube_strict),
                description = stringResource(R.string.settings_youtube_strict_desc),
            )
        }
        KeepFilterOn { context.openVpnSettings() }
        SectionTitle(stringResource(R.string.settings_section_more))
        NavRow(stringResource(R.string.settings_lists), stringResource(R.string.settings_lists_desc), onOpenLists)
        NavRow(stringResource(R.string.settings_allowlist), stringResource(R.string.settings_allowlist_desc), onOpenAllowlist)
        NavRow(stringResource(R.string.settings_activity), stringResource(R.string.settings_activity_desc), onOpenActivity)
        NavRow(stringResource(R.string.settings_bypass), stringResource(R.string.settings_bypass_desc), onOpenFilterBypass)
        NavRow(stringResource(R.string.settings_keep_running), stringResource(R.string.settings_keep_running_desc), onOpenKeepRunning)
        NavRow(stringResource(R.string.settings_about), null, onOpenAbout)
    }
}

/** Always-on VPN as the strongest guard against kills, and the lockdown trade-off (decision 0038). */
@Composable
private fun KeepFilterOn(onOpenVpnSettings: () -> Unit) {
    SectionTitle(stringResource(R.string.settings_section_keep_filter))
    Body(stringResource(R.string.settings_keep_filter_body))
    BulletList(stringArrayResource(R.array.settings_keep_filter_steps).toList())
    OutlinedButton(onClick = onOpenVpnSettings) { Text(stringResource(R.string.action_vpn_settings)) }
    Hint(stringResource(R.string.settings_lockdown_body))
}

@Composable
private fun NavRow(
    title: String,
    description: String?,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (description != null) Hint(description)
        HorizontalDivider(Modifier.padding(top = 8.dp))
    }
}

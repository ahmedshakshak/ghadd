package com.ghadd.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.common.choiceLabel
import com.ghadd.app.ui.common.description
import com.ghadd.app.ui.theme.ThemeChoice
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction

const val SAFETY_CHECK_TAG = "shield_mode_safety_check"

/** "How the shield hides" (decision 0045, was "Shield mode"), with "How covers look" (decision 0061). */
@Composable
fun ShieldModeScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val current = state.settings?.shieldMode
    ScreenScaffold(stringResource(R.string.settings_mode), stringResource(R.string.navigate_up), onBack) {
        GroupCard {
            Column(Modifier.selectableGroup()) {
                ShieldMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) RowDivider()
                    RadioRow(
                        selected = current == mode,
                        onSelect = { viewModel.setShieldMode(mode) },
                        title = stringResource(mode.choiceLabel()),
                        description = stringResource(mode.description(viewModel.adCoverAllowed)),
                    )
                }
            }
        }
        // Cover-first needs Android 14 (decisions 0005, 0009); older phones cover only ads, with a peek (0060). A note here, not on Home.
        if (viewModel.sdkInt < COVER_FIRST_MIN_SDK) {
            InfoCard(stringResource(R.string.warn_old_android_title), stringResource(R.string.warn_old_android_body))
        }
        state.settings?.let { GroupCard { SafetyCheckRow(it, viewModel) } }
        // Decision 0061: how covers look sits with the mode, which decides the default look.
        val settings = state.settings
        if (settings != null) {
            GroupCard {
                CoverLookBlock(settings, viewModel::setCoverLook, viewModel::setBlurStrength)
            }
        }
    }
}

/**
 * Decision 0053: cover each new person until checked. Null follows the mode, so the row says which.
 * It sits under the modes, which decide its default (moved from Advanced, 2026-12-22).
 * All people hides everyone with no check, so the row does nothing there.
 */
@Composable
private fun SafetyCheckRow(
    s: FilterSettings,
    viewModel: SettingsViewModel,
) {
    val why = genderCheckWhy(s)
    val details = mutableListOf(stringResource(R.string.safety_check_desc))
    if (s.safetyCheckFirst == null) {
        val default = FilterSettings.safetyCheckFirstDefault(s.shieldMode)
        details.add(stringResource(if (default) R.string.safety_check_mode_on else R.string.safety_check_mode_off))
    }
    if (s.shieldMode == ShieldMode.SMART_STRICT && viewModel.coverFirstSupported) {
        details.add(stringResource(R.string.safety_check_risky))
    }
    SwitchRow(
        checked = s.safetyCheckFirstEffective,
        onChange = viewModel::setSafetyCheckFirst,
        title = stringResource(R.string.safety_check),
        details = details,
        enabled = why == null,
        note = why?.let { stringResource(it) },
        modifier = Modifier.testTag(SAFETY_CHECK_TAG),
    )
}

/** "Apps that block screenshots": cover them, or leave them alone (decisions 0005, 0029). */
@Composable
fun ProtectedScreensScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val cover = state.settings?.coverProtectedScreens
    ScreenScaffold(stringResource(R.string.settings_protected), stringResource(R.string.navigate_up), onBack) {
        Hint(stringResource(R.string.settings_protected_body))
        GroupCard {
            Column(Modifier.selectableGroup()) {
                RadioRow(
                    selected = cover == false,
                    onSelect = { viewModel.setCoverProtectedScreens(false) },
                    title = stringResource(R.string.settings_protected_leave),
                    description = stringResource(R.string.settings_protected_leave_desc),
                )
                RowDivider()
                RadioRow(
                    selected = cover == true,
                    onSelect = { viewModel.setCoverProtectedScreens(true) },
                    title = stringResource(R.string.settings_protected_cover),
                    description = stringResource(R.string.settings_protected_cover_desc),
                )
            }
        }
    }
}

/** YouTube Restricted Mode: Moderate or Strict (decision 0008). */
@Composable
fun YouTubeScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val level = state.settings?.youTubeRestriction
    ScreenScaffold(stringResource(R.string.settings_youtube), stringResource(R.string.navigate_up), onBack) {
        GroupCard {
            Column(Modifier.selectableGroup()) {
                RadioRow(
                    selected = level == YouTubeRestriction.MODERATE,
                    onSelect = { viewModel.setYouTube(YouTubeRestriction.MODERATE) },
                    title = stringResource(R.string.settings_youtube_moderate),
                    description = stringResource(R.string.settings_youtube_moderate_desc),
                )
                RowDivider()
                RadioRow(
                    selected = level == YouTubeRestriction.STRICT,
                    onSelect = { viewModel.setYouTube(YouTubeRestriction.STRICT) },
                    title = stringResource(R.string.settings_youtube_strict),
                    description = stringResource(R.string.settings_youtube_strict_desc),
                )
            }
        }
    }
}

/** "Appearance": the phone's setting, light or dark (decision 0045, amended). */
@Composable
fun AppearanceScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    ScreenScaffold(stringResource(R.string.settings_appearance), stringResource(R.string.navigate_up), onBack) {
        GroupCard {
            Column(Modifier.selectableGroup()) {
                ThemeChoice.entries.forEachIndexed { index, choice ->
                    if (index > 0) RowDivider()
                    RadioRow(
                        selected = state.theme == choice,
                        onSelect = { viewModel.setTheme(choice) },
                        title = stringResource(choice.label),
                    )
                }
            }
        }
    }
}

package com.ghadd.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.GroupLabel
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.InfoCard
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.Segmented
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import kotlin.math.roundToInt

const val HIDE_PEOPLE_TAG = "advanced_hide_people"
const val COVER_ADS_TAG = "advanced_cover_ads"
const val PAUSE_INSTEAD_TAG = "advanced_pause_instead"
const val WAYS_OUT_SEEN_TAG = "advanced_ways_out_seen"
const val LIGHT_MODE_TAG = "advanced_light_mode"
const val COVER_REST_TAG = "advanced_cover_rest"

/**
 * "Advanced shield settings" (decision 0047): which parts of the screen shield work, grouped by
 * feature. Rows that do nothing now stay, dimmed, with a short note on why.
 */
@Composable
fun AdvancedShieldScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val askPause by viewModel.askPauseInstead.collectAsState()
    ScreenScaffold(stringResource(R.string.settings_advanced_title), stringResource(R.string.navigate_up), onBack) {
        val s = state.settings
        if (s == null) {
            Body(stringResource(R.string.settings_loading))
        } else {
            Hint(stringResource(R.string.advanced_intro))
            GroupCard {
                SwitchRow(
                    checked = s.hidePeople,
                    onChange = viewModel::setHidePeople,
                    title = stringResource(R.string.advanced_hide_people),
                    details = listOf(stringResource(R.string.advanced_hide_people_desc)),
                    modifier = Modifier.testTag(HIDE_PEOPLE_TAG),
                )
                RowDivider()
                LightModeRow(s, state.genderModelMillis, state.gpuDownload, viewModel)
                RowDivider()
                CoverRestRow(s, viewModel)
            }
            // Decision 0011 fallback: a build that may not cover ads has no ad rows.
            if (viewModel.adCoverAllowed) AdsGroup(s, viewModel)
            RiskyMomentsGroup(s, viewModel)
        }
    }
    if (askPause) NothingLeftDialog(viewModel, state.settings?.shieldMode)
}

@Composable
private fun AdsGroup(
    s: FilterSettings,
    viewModel: SettingsViewModel,
) {
    // The ad cover needs a cover-first mode. Android 11 to 13 cover ads too, with a short peek (decision 0060).
    val why = R.string.advanced_blur_no_ads.takeIf { s.shieldMode == ShieldMode.BLUR }
    val usable = why == null
    val parts = usable && s.coverAds
    val details = mutableListOf(stringResource(R.string.advanced_cover_ads_desc), stringResource(R.string.advanced_ads_ways_out))
    if (!viewModel.coverFirstSupported) details.add(stringResource(R.string.advanced_ads_peek_note))
    GroupLabel(stringResource(R.string.advanced_group_ads))
    if (s.adWaysOutWereOff) {
        InfoCard(stringResource(R.string.advanced_ways_out_back_title), stringResource(R.string.advanced_ways_out_back_body)) {
            TextButton(onClick = viewModel::adWaysOutSeen, modifier = Modifier.testTag(WAYS_OUT_SEEN_TAG)) {
                Text(stringResource(R.string.advanced_ways_out_back_ok))
            }
        }
    }
    GroupCard {
        SwitchRow(
            checked = s.coverAds,
            onChange = viewModel::setCoverAds,
            title = stringResource(R.string.advanced_cover_ads),
            details = details,
            enabled = usable,
            note = why?.let { stringResource(it) },
            modifier = Modifier.testTag(COVER_ADS_TAG),
        )
        RowDivider()
        Block(R.string.advanced_ad_nobody, enabled = parts) {
            Column(Modifier.selectableGroup()) {
                RadioRow(
                    selected = s.adWithNobody == AdWithNobody.SHOW,
                    onSelect = { viewModel.setAdWithNobody(AdWithNobody.SHOW) },
                    title = stringResource(R.string.advanced_ad_nobody_show),
                    description = stringResource(R.string.advanced_ad_nobody_show_desc),
                    enabled = parts,
                )
                RadioRow(
                    selected = s.adWithNobody == AdWithNobody.KEEP_COVERED,
                    onSelect = { viewModel.setAdWithNobody(AdWithNobody.KEEP_COVERED) },
                    title = stringResource(R.string.advanced_ad_nobody_keep),
                    enabled = parts,
                )
            }
        }
        RowDivider()
        // Moved here from the main Settings screen (decision 0047). Same values, same behaviour.
        Block(R.string.settings_delay, enabled = parts) {
            Segmented(
                options = CloseButtonDelay.entries,
                selected = s.closeButtonDelay,
                onSelect = viewModel::setCloseButtonDelay,
                label = { pluralStringResource(R.plurals.settings_delay_seconds, it.seconds, it.seconds) },
                wide = true,
                enabled = parts,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            Hint(stringResource(R.string.settings_delay_body), enabled = parts)
        }
    }
}

/**
 * Why a row about the gender check does nothing now: All people hides everyone with no check. With
 * Hide people while scrolling off the special cases still check people, so it applies (decision 0059).
 */
@StringRes
internal fun genderCheckWhy(s: FilterSettings): Int? = R.string.safety_check_needs_gender.takeIf { HideChoice.of(s) == HideChoice.ALL }

/**
 * Decision 0055: light mode for slow phones. Automatic decides from one gender-model run, which the
 * shield measures when it opens its models. Once measured, the row says whether light mode is on now,
 * and where the download of the faster gender model is.
 */
@Composable
private fun LightModeRow(
    s: FilterSettings,
    genderModelMillis: Long?,
    download: GpuDownloadStatus?,
    viewModel: SettingsViewModel,
) {
    val why = genderCheckWhy(s)
    val enabled = why == null
    Block(R.string.light_mode, enabled = enabled) {
        Hint(stringResource(R.string.light_mode_desc), enabled = enabled)
        Segmented(
            options = LightMode.entries,
            selected = s.lightMode,
            onSelect = viewModel::setLightMode,
            label = { stringResource(lightModeLabel(it)) },
            wide = true,
            enabled = enabled,
            modifier = Modifier.padding(vertical = 4.dp).testTag(LIGHT_MODE_TAG),
        )
        Hint(stringResource(R.string.light_mode_automatic_desc), enabled = enabled)
        if (s.lightMode == LightMode.AUTOMATIC && genderModelMillis != null) {
            val now = if (s.lightMode.isOn(genderModelMillis)) R.string.light_mode_now_on else R.string.light_mode_now_off
            Hint(stringResource(now), enabled = enabled)
        }
        download?.line()?.let { Hint(it, enabled = enabled) }
        if (why != null) Hint(stringResource(why))
    }
}

/** Decision 0057: where the faster gender model's download is, or null on a phone that needs none. */
@Composable
private fun GpuDownloadStatus.line(): String? {
    val size = ((size ?: return null) / BYTES_PER_MEGABYTE).roundToInt()
    return when (phase) {
        GpuDownloadPhase.NOT_NEEDED -> null
        GpuDownloadPhase.WAITING_FOR_WIFI -> stringResource(R.string.light_mode_model_waiting, size)
        GpuDownloadPhase.DOWNLOADING ->
            stringResource(R.string.light_mode_model_downloading, ((bytes ?: 0L) / BYTES_PER_MEGABYTE).roundToInt(), size)
        GpuDownloadPhase.DOWNLOADED -> stringResource(R.string.light_mode_model_downloaded, size)
        GpuDownloadPhase.FAILED -> stringResource(R.string.light_mode_model_failed, size)
    }
}

private const val BYTES_PER_MEGABYTE = 1_000_000.0

@StringRes
private fun lightModeLabel(mode: LightMode): Int =
    when (mode) {
        LightMode.AUTOMATIC -> R.string.light_mode_automatic
        LightMode.ON -> R.string.light_mode_on
        LightMode.OFF -> R.string.light_mode_off
    }

/**
 * Decision 0055: light mode checks only the biggest people. This switch covers or shows the rest. Null
 * follows the mode, as Safety check first does. Light mode Off checks everyone, so the row does nothing there.
 */
@Composable
private fun CoverRestRow(
    s: FilterSettings,
    viewModel: SettingsViewModel,
) {
    val why = genderCheckWhy(s) ?: R.string.cover_rest_needs_light.takeIf { s.lightMode == LightMode.OFF }
    val details = mutableListOf(stringResource(R.string.cover_rest_desc))
    if (s.coverRest == null) {
        val default = FilterSettings.coverRestDefault(s.shieldMode)
        details.add(stringResource(if (default) R.string.cover_rest_mode_on else R.string.cover_rest_mode_off))
    }
    SwitchRow(
        checked = s.coverRestEffective,
        onChange = viewModel::setCoverRest,
        title = stringResource(R.string.cover_rest),
        details = details,
        enabled = why == null,
        note = why?.let { stringResource(it) },
        modifier = Modifier.testTag(COVER_REST_TAG),
    )
}

/** Sponsored posts and the start of Reels and Shorts: Smart Strict only (decision 0009). No Sponsored row without ad covering (0011). */
@Composable
private fun RiskyMomentsGroup(
    s: FilterSettings,
    viewModel: SettingsViewModel,
) {
    // Decision 0059: the same with Hide people while scrolling off. These moments are then special cases.
    val why =
        when {
            !viewModel.coverFirstSupported -> R.string.advanced_needs_android_14
            s.shieldMode != ShieldMode.SMART_STRICT -> R.string.advanced_needs_smart
            else -> null
        }
    GroupLabel(stringResource(R.string.advanced_group_risky))
    GroupCard {
        if (viewModel.adCoverAllowed) {
            SwitchRow(
                checked = s.coverFirstSponsored,
                onChange = viewModel::setCoverFirstSponsored,
                title = stringResource(R.string.advanced_sponsored),
                enabled = why == null,
                note = why?.let { stringResource(it) },
            )
            RowDivider()
        }
        SwitchRow(
            checked = s.coverFirstShortVideoStart,
            onChange = viewModel::setCoverFirstShortVideoStart,
            title = stringResource(R.string.advanced_short_video),
            enabled = why == null,
            note = why?.let { stringResource(it) },
        )
    }
}

/** The shield would do nothing (decisions 0047, 0059): the switch off and no special case left. Pause it instead. */
@Composable
private fun NothingLeftDialog(
    viewModel: SettingsViewModel,
    mode: ShieldMode?,
) {
    AlertDialog(
        onDismissRequest = viewModel::keepOn,
        title = { Text(stringResource(R.string.advanced_both_off_title)) },
        text = {
            Text(
                stringResource(
                    when {
                        !viewModel.adCoverAllowed -> R.string.advanced_both_off_body_no_ads
                        mode == ShieldMode.BLUR -> R.string.advanced_both_off_body_blur
                        // Decision 0060: there only full-screen ads are checked with the switch off.
                        !viewModel.coverFirstSupported -> R.string.advanced_both_off_body_old
                        else -> R.string.advanced_both_off_body
                    },
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = viewModel::pauseInstead, modifier = Modifier.testTag(PAUSE_INSTEAD_TAG)) {
                Text(stringResource(R.string.advanced_both_off_pause))
            }
        },
        dismissButton = {
            TextButton(onClick = viewModel::keepOn) { Text(stringResource(R.string.advanced_both_off_keep)) }
        },
    )
}

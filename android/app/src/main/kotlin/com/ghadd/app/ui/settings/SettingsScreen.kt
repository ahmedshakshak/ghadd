package com.ghadd.app.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.GhaddIcons
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.GroupLabel
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.NavRow
import com.ghadd.app.ui.common.RadioRow
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SwitchRow
import com.ghadd.app.ui.common.categoryShortNameRes
import com.ghadd.app.ui.common.description
import com.ghadd.app.ui.common.dimmedUnless
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.label
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.core.model.DnsServerUrl
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.YouTubeRestriction
import kotlin.math.roundToInt

const val SENSITIVITY_TAG = "settings_sensitivity"
const val KEEP_REPORTS_TAG = "settings_keep_reports"
const val PAUSE_BUTTON_TAG = "settings_pause_button"

/** Where the Settings rows lead. */
class SettingsNavigation(
    val back: () -> Unit = {},
    val lists: () -> Unit = {},
    val shieldIgnored: () -> Unit = {},
    val filterIgnored: () -> Unit = {},
    val shieldMode: () -> Unit = {},
    val protectedScreens: () -> Unit = {},
    val advanced: () -> Unit = {},
    val youTube: () -> Unit = {},
    val dnsServer: () -> Unit = {},
    val keepRunning: () -> Unit = {},
    val about: () -> Unit = {},
    val activity: () -> Unit = {},
    val reports: () -> Unit = {},
    val appearance: () -> Unit = {},
)

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    navigation: SettingsNavigation,
) {
    val state by viewModel.state.collectAsState()
    SettingsContent(state, navigation, viewModel)
}

/**
 * Settings, grouped by feature (Direction B, decision 0045): Screen shield, Site filter, App, then
 * Recent activity last (item 7).
 */
@Composable
fun SettingsContent(
    state: SettingsUiState,
    navigation: SettingsNavigation,
    viewModel: SettingsViewModel,
) {
    ScreenScaffold(stringResource(R.string.settings_title), stringResource(R.string.navigate_up), navigation.back) {
        val s = state.settings
        if (s == null) {
            Body(stringResource(R.string.settings_loading))
        } else {
            GroupLabel(stringResource(R.string.home_shield), GhaddIcons.Screen)
            ShieldGroup(s, navigation, viewModel)
            GroupLabel(stringResource(R.string.home_filter), GhaddIcons.Globe)
            GroupCard {
                NavRow(stringResource(R.string.settings_lists), listsSummary(state.enabledCategories), navigation.lists)
                RowDivider()
                NavRow(stringResource(R.string.settings_bypass), appsCount(s.filterBypassApps.size), navigation.filterIgnored)
                RowDivider()
                NavRow(stringResource(R.string.settings_youtube), stringResource(s.youTubeRestriction.label()), navigation.youTube)
                RowDivider()
                NavRow(stringResource(R.string.settings_dns), dnsServerSummary(s, state.dnsServerFailing), navigation.dnsServer)
                RowDivider()
                ResetRow(ResetPart.SITE_FILTER, viewModel::resetSiteFilter)
            }
        }
        GroupLabel(stringResource(R.string.settings_group_app), GhaddIcons.Apps)
        GroupCard {
            LanguageBlock(state.language, viewModel::setLanguage)
            RowDivider()
            NavRow(stringResource(R.string.settings_appearance), stringResource(state.theme.label), navigation.appearance)
            RowDivider()
            NavRow(
                stringResource(R.string.settings_keep_running),
                stringResource(R.string.settings_keep_running_desc),
                navigation.keepRunning,
            )
            RowDivider()
            NavRow(stringResource(R.string.settings_about), stringResource(R.string.settings_about_desc), navigation.about)
            // Advanced, next to About (decision 0046). Only the user's own Share sends a report.
            RowDivider()
            SwitchRow(
                checked = state.keepReports,
                onChange = viewModel::setKeepReports,
                title = stringResource(R.string.settings_reports_switch),
                details = listOf(stringResource(R.string.settings_reports_switch_desc)),
                modifier = Modifier.testTag(KEEP_REPORTS_TAG),
            )
            if (state.keepReports || state.reportCount > 0) {
                RowDivider()
                NavRow(
                    stringResource(R.string.reports_title),
                    if (state.reportCount == 0) {
                        stringResource(R.string.reports_none)
                    } else {
                        pluralStringResource(R.plurals.settings_reports_count, state.reportCount, state.reportCount)
                    },
                    navigation.reports,
                )
            }
        }
        GroupCard(Modifier.padding(top = 8.dp)) {
            val recording = state.settings?.recordActivity != false
            NavRow(
                stringResource(R.string.settings_activity),
                stringResource(if (recording) R.string.settings_activity_desc else R.string.settings_activity_off),
                navigation.activity,
                icon = GhaddIcons.List,
            )
        }
    }
}

@Composable
private fun ShieldGroup(
    s: FilterSettings,
    navigation: SettingsNavigation,
    viewModel: SettingsViewModel,
) {
    val choice = HideChoice.of(s)
    // Decision 0047: with Hide people off these rows do nothing. They stay, dimmed, with a note.
    val people = s.hidePeople
    val needsPeople = stringResource(R.string.settings_needs_people)
    GroupCard {
        Block(R.string.settings_who, enabled = people) {
            Column(Modifier.selectableGroup()) {
                HideChoice.entries.forEach { option ->
                    RadioRow(
                        selected = choice == option,
                        onSelect = { viewModel.setChoice(option) },
                        title = stringResource(option.label()),
                        description = option.description()?.let { stringResource(it) },
                        enabled = people,
                    )
                }
            }
            if (!people) Hint(needsPeople)
        }
        // Sensitivity has no effect when every person is hidden (decision 0044).
        if (choice != HideChoice.ALL) {
            RowDivider()
            SensitivityBlock(s.hideThreshold, viewModel::setSensitivity, enabled = people, note = needsPeople)
        }
        RowDivider()
        NavRow(stringResource(R.string.settings_allowlist), appsCount(s.shieldAllowlist.size), navigation.shieldIgnored)
        RowDivider()
        NavRow(
            stringResource(R.string.settings_mode),
            if (people) stringResource(s.shieldMode.label()) else needsPeople,
            navigation.shieldMode,
            enabled = people,
        )
        RowDivider()
        NavRow(
            stringResource(R.string.settings_protected),
            if (people) {
                stringResource(if (s.coverProtectedScreens) R.string.settings_protected_cover else R.string.settings_protected_leave)
            } else {
                needsPeople
            },
            navigation.protectedScreens,
            enabled = people,
        )
        RowDivider()
        // Decision 0058: it also works with Hide people off, so it is never dimmed.
        SwitchRow(
            checked = s.pauseButton,
            onChange = viewModel::setPauseButton,
            title = stringResource(R.string.pause_button_switch),
            details = listOf(stringResource(R.string.pause_button_switch_desc), stringResource(R.string.pause_button_switch_x)),
            modifier = Modifier.testTag(PAUSE_BUTTON_TAG),
        )
        RowDivider()
        NavRow(stringResource(R.string.settings_advanced), stringResource(advancedSummary(s)), navigation.advanced)
        RowDivider()
        ResetRow(ResetPart.SHIELD, viewModel::resetShield)
    }
}

/** What the Advanced row says is on (decision 0047). The app never saves both parts off. */
@StringRes
private fun advancedSummary(s: FilterSettings): Int =
    when {
        !s.hidePeople && s.coverFirstSponsored -> R.string.settings_advanced_ads_only_sponsored
        !s.hidePeople -> R.string.settings_advanced_ads_only
        !s.coverAds -> R.string.settings_advanced_people_only
        else -> R.string.settings_advanced_all
    }

/** A titled block inside a group, such as "Who to hide". [enabled] false dims the title. */
@Composable
internal fun Block(
    @StringRes title: Int,
    value: String? = null,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = LocalContentColor.current.dimmedUnless(enabled),
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (value != null) {
                Text(
                    value,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary.dimmedUnless(enabled),
                )
            }
        }
        content()
    }
}

/** Five stops from "Hide less" (start) to "Hide more" (end), with no number (items 4, 13). The middle is Balanced. */
@Composable
private fun SensitivityBlock(
    value: Float,
    onChange: (Float) -> Unit,
    enabled: Boolean = true,
    note: String? = null,
) {
    val stop = sensitivityStop(value)
    val name = stringResource(SENSITIVITY_NAMES[stop])
    val title = stringResource(R.string.settings_sensitivity_slider)
    Block(R.string.settings_sensitivity, value = name, enabled = enabled) {
        Slider(
            value = stop.toFloat(),
            onValueChange = { onChange(SENSITIVITY_STOPS[it.roundToInt().coerceIn(0, SENSITIVITY_STOPS.lastIndex)]) },
            enabled = enabled,
            valueRange = 0f..SENSITIVITY_STOPS.lastIndex.toFloat(),
            steps = SENSITIVITY_STOPS.size - 2,
            modifier =
                Modifier.testTag(SENSITIVITY_TAG).semantics {
                    contentDescription = title
                    stateDescription = name
                },
        )
        Row(Modifier.fillMaxWidth()) {
            Hint(stringResource(R.string.settings_sensitivity_less), Modifier.weight(1f), enabled = enabled)
            Hint(stringResource(R.string.settings_sensitivity_more), enabled = enabled)
        }
        Hint(stringResource(R.string.settings_sensitivity_hint), Modifier.padding(top = 6.dp), enabled = enabled)
        if (!enabled && note != null) Hint(note)
    }
}

/** Names of the five stops, in slider order: from "Hide less" to "Hide more". */
val SENSITIVITY_NAMES: List<Int> =
    listOf(
        R.string.sensitivity_least,
        R.string.sensitivity_less,
        R.string.sensitivity_balanced,
        R.string.sensitivity_more,
        R.string.sensitivity_most,
    )

/** "Language / اللغة": the phone's language, English or Arabic (item 9). */
@Composable
private fun LanguageBlock(
    current: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
) {
    Block(R.string.settings_language) {
        Column(Modifier.selectableGroup()) {
            AppLanguage.entries.forEach { language ->
                RadioRow(
                    selected = current == language,
                    onSelect = { onSelect(language) },
                    title =
                        stringResource(
                            when (language) {
                                AppLanguage.SYSTEM -> R.string.lang_system
                                AppLanguage.ENGLISH -> R.string.lang_english
                                AppLanguage.ARABIC -> R.string.lang_arabic
                            },
                        ),
                )
            }
        }
    }
}

@Composable
private fun appsCount(count: Int): String =
    if (count == 0) stringResource(R.string.settings_none) else pluralStringResource(R.plurals.settings_apps_count, count, count)

/** "Adult, gambling, dating and 4 more". */
@Composable
private fun listsSummary(categories: List<String>?): String {
    if (categories == null) return stringResource(R.string.settings_lists_not_downloaded)
    if (categories.isEmpty()) return stringResource(R.string.settings_none)
    val names = categories.map { c -> categoryShortNameRes(c)?.let { stringResource(it) } ?: c }
    val shown = names.take(3).joinToString(stringResource(R.string.settings_lists_separator))
    val more = names.size - 3
    val text = if (more > 0) pluralStringResource(R.plurals.settings_lists_summary, more, shown, more) else shown
    val locale = LocalConfiguration.current.locales[0]
    return text.replaceFirstChar { it.titlecase(locale) }
}

/** The server Ghadd uses now (decision 0048): Cloudflare, the user's server, or Cloudflare while it fails. */
@Composable
private fun dnsServerSummary(
    s: FilterSettings,
    failing: Boolean,
): String {
    val host = DnsServerUrl.parse(s.dnsServer)?.host ?: return stringResource(R.string.settings_dns_default)
    return if (failing) stringResource(R.string.settings_dns_failing, isolate(host)) else isolate(host)
}

@StringRes
fun YouTubeRestriction.label(): Int =
    when (this) {
        YouTubeRestriction.MODERATE -> R.string.settings_youtube_moderate
        YouTubeRestriction.STRICT -> R.string.settings_youtube_strict
    }

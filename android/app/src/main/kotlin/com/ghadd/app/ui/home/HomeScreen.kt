package com.ghadd.app.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ghadd.app.R
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.common.AppIcon
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGateHost
import com.ghadd.app.ui.common.Emblem
import com.ghadd.app.ui.common.EmblemTone
import com.ghadd.app.ui.common.GhaddIcons
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.Logo
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.ScreenTitle
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.onLabel
import com.ghadd.app.ui.common.openAccessibilitySettings
import com.ghadd.app.ui.common.openUrl
import com.ghadd.app.ui.common.rememberVpnPermissionRequester
import com.ghadd.app.ui.common.riskyOnLabel
import com.ghadd.app.ui.common.uiLocale
import com.ghadd.app.ui.guide.GuideTopic
import com.ghadd.app.ui.guide.rememberSettingsOpener
import com.ghadd.app.ui.theme.statusColors
import kotlinx.coroutines.delay
import kotlin.time.Duration

const val FILTER_ROW_TAG = "home_filter_row"
const val SHIELD_ROW_TAG = "home_shield_row"
const val IGNORED_BAR_TAG = "home_ignored_bar"
const val LAST_APP_TILE_TAG = "home_last_app_tile"

/** Where Home's links lead. Navigation lives in the nav host. */
class HomeNavigation(
    val openSettings: () -> Unit = {},
    val openShieldIgnored: () -> Unit = {},
    val openFilterIgnored: () -> Unit = {},
    val openKeepRunning: () -> Unit = {},
    val openDnsServer: () -> Unit = {},
    val openReports: () -> Unit = {},
)

/**
 * Home (decision 0045): one headline, then one row per part, each with its own button. Turn on
 * and the fixes pass through the disclosures first (decision 0040). [askVpnPermission] and
 * [openAccessibilitySettings] run the system steps; tests replace them.
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    navigation: HomeNavigation,
    askVpnPermission: () -> Unit = rememberVpnPermissionRequester { granted -> if (granted) viewModel.startProtection() },
    openAccessibilitySettings: () -> Unit = rememberSettingsOpener(GuideTopic.ACCESSIBILITY),
) {
    val state by viewModel.state.collectAsState()
    val ignored by viewModel.ignoredBar.collectAsState()
    val canReport by viewModel.canReport.collectAsState()
    val context = LocalContext.current
    val openPrivateDns = rememberSettingsOpener(GuideTopic.PRIVATE_DNS)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val latestVersionUrl = stringResource(R.string.home_releases_url)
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
            ignoredBar = ignored,
            canReport = canReport,
            actions =
                HomeActions(
                    pause = viewModel::pause,
                    resumeFilter = viewModel::resumeFilter,
                    resumeShield = viewModel::resumeShield,
                    turnOnFilter = viewModel::turnOnFilter,
                    turnOnShield = viewModel::turnOnShield,
                    openPrivateDns = openPrivateDns,
                    getLatestVersion = { context.openUrl(latestVersionUrl) },
                    // The banking dialog already says what to do: switch Ghadd off. No turn-on guide.
                    openAccessibility = { context.openAccessibilitySettings() },
                    ignoreLastApp = viewModel::ignoreLastApp,
                    undoIgnore = viewModel::undoIgnore,
                    dismissIgnoredBar = viewModel::dismissIgnoredBar,
                    reportWrongCover = viewModel::reportWrongCover,
                    turnOnSafetyCheckFirst = viewModel::turnOnSafetyCheckFirst,
                    hideMore = viewModel::hideMore,
                    checkCanReport = viewModel::checkCanReport,
                    sendReport = { viewModel.saveReport(navigation.openReports) },
                ),
            navigation = navigation,
        )
    }
}

/** What Home's buttons do. */
class HomeActions(
    val pause: (Feature, Duration?) -> Unit = { _, _ -> },
    val resumeFilter: () -> Unit = {},
    val resumeShield: () -> Unit = {},
    val turnOnFilter: () -> Unit = {},
    val turnOnShield: () -> Unit = {},
    val openPrivateDns: () -> Unit = {},
    val getLatestVersion: () -> Unit = {},
    /** "A banking app will not open?": the shield is on, so its disclosure was agreed. */
    val openAccessibility: () -> Unit = {},
    val ignoreLastApp: () -> Unit = {},
    val undoIgnore: () -> Unit = {},
    val dismissIgnoredBar: () -> Unit = {},
    val reportWrongCover: () -> Unit = {},
    val turnOnSafetyCheckFirst: () -> Unit = {},
    val hideMore: () -> Unit = {},
    val checkCanReport: () -> Unit = {},
    /** Saves the last minute as a report and opens Reports. The user sends it from there. */
    val sendReport: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeContent(
    state: HomeUiState,
    actions: HomeActions = HomeActions(),
    navigation: HomeNavigation = HomeNavigation(),
    ignoredBar: AppEntry? = null,
    canReport: Boolean = false,
) {
    var sheetFor by rememberSaveable { mutableStateOf<Feature?>(null) }
    var bankingHelp by rememberSaveable { mutableStateOf(false) }
    var missed by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo()
                        Spacer(Modifier.width(10.dp))
                        ScreenTitle(stringResource(R.string.home_title))
                    }
                },
                actions = {
                    TextButton(onClick = navigation.openSettings) {
                        Icon(GhaddIcons.Gear, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.home_open_settings), fontWeight = FontWeight.SemiBold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (ignoredBar != null) IgnoredBar(ignoredBar, actions, navigation)
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding)) {
            // At least one screen tall, so the last-app card sits at the bottom, as in the design.
            val screen = maxHeight
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = screen)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.loading) {
                    LoadingHome()
                } else {
                    Headline(state)
                    FilterRow(state, actions, navigation) { sheetFor = Feature.FILTER }
                    ShieldRow(state, actions, navigation) { sheetFor = Feature.SHIELD }
                    Spacer(Modifier.weight(1f))
                    LastAppCard(state, actions, navigation) { missed = true }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
    sheetFor?.let { feature ->
        PauseSheet(
            feature = feature,
            onPause = { duration ->
                sheetFor = null
                actions.pause(feature, duration)
            },
            onDismiss = { sheetFor = null },
            onBankingHelp = {
                sheetFor = null
                bankingHelp = true
            },
        )
    }
    if (missed && state.missedOffered) {
        MissedSheet(state, actions, canReport) { missed = false }
    }
    if (bankingHelp) {
        AlertDialog(
            onDismissRequest = { bankingHelp = false },
            title = { Text(stringResource(R.string.pause_banking)) },
            text = { Text(stringResource(R.string.pause_banking_body)) },
            confirmButton = {
                TextButton(onClick = {
                    bankingHelp = false
                    actions.openAccessibility()
                }) { Text(stringResource(R.string.pause_banking_action)) }
            },
            dismissButton = { TextButton(onClick = { bankingHelp = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** The emblem, the headline and, when not all is well, one line on what it means. */
@Composable
private fun Headline(state: HomeUiState) {
    val tone = state.headline
    Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
        Emblem(
            when (tone) {
                Tone.ON -> EmblemTone.ON
                Tone.PAUSED -> EmblemTone.PAUSED
                Tone.ATTENTION -> EmblemTone.ATTENTION
            },
        )
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(
                when (tone) {
                    Tone.ON -> R.string.home_headline_on
                    Tone.PAUSED -> R.string.home_headline_paused
                    Tone.ATTENTION -> R.string.home_headline_attention
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
        subline(state)?.let { Hint(stringResource(it), Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
    }
}

@StringRes
private fun subline(state: HomeUiState): Int? {
    val filter = state.filter.tone
    val shield = state.shield.tone
    return when (state.headline) {
        Tone.ON -> null
        Tone.ATTENTION ->
            when {
                filter == Tone.ATTENTION && shield == Tone.ATTENTION -> R.string.home_sub_both_attention
                filter == Tone.ATTENTION -> R.string.home_sub_filter_attention
                else -> R.string.home_sub_shield_attention
            }
        Tone.PAUSED ->
            when {
                filter == Tone.PAUSED && shield == Tone.PAUSED -> R.string.home_sub_both_paused
                filter == Tone.PAUSED -> R.string.home_sub_filter_paused
                else -> R.string.home_sub_shield_paused
            }
    }
}

/** One link under a row: its words and where it leads. [description] is what TalkBack says. */
private class RowLink(
    val text: String,
    val onClick: () -> Unit,
    val description: String? = null,
)

@Composable
private fun FilterRow(
    state: HomeUiState,
    actions: HomeActions,
    navigation: HomeNavigation,
    openPause: () -> Unit,
) {
    val status = state.filter
    val ignoredLink =
        RowLink(
            if (state.filterIgnoredApps > 0) {
                stringResource(R.string.home_apps_ignored_count, state.filterIgnoredApps)
            } else {
                stringResource(R.string.home_apps_ignored)
            },
            navigation.openFilterIgnored,
            stringResource(R.string.settings_bypass),
        )
    val why = RowLink(stringResource(R.string.home_why), navigation.openKeepRunning)
    FeatureRow(
        tag = FILTER_ROW_TAG,
        icon = GhaddIcons.Globe,
        title = stringResource(R.string.home_filter),
        status =
            when (status) {
                FilterStatus.ON -> stringResource(R.string.home_filter_on)
                FilterStatus.STARTING -> stringResource(R.string.home_filter_starting)
                FilterStatus.GETTING_LISTS -> stringResource(R.string.home_filter_getting_lists)
                FilterStatus.PAUSED -> pausedText(state.filterPausedUntil)
                FilterStatus.NOT_SET_UP -> stringResource(R.string.feature_not_set_up)
                FilterStatus.STOPPED_BY_PHONE -> stringResource(R.string.home_filter_stopped)
                FilterStatus.OFF_IN_SETTINGS -> stringResource(R.string.home_filter_off)
                FilterStatus.OTHER_VPN -> stringResource(R.string.home_filter_other_vpn)
                FilterStatus.PRIVATE_DNS -> stringResource(R.string.home_filter_private_dns)
            },
        tone = status.tone,
        onOpen = navigation.openSettings,
        pauseDescription = stringResource(R.string.pause_title_filter),
        onPause = openPause.takeIf { status.tone == Tone.ON },
        say =
            when (status) {
                FilterStatus.NOT_SET_UP -> stringResource(R.string.home_filter_not_set_up_say)
                FilterStatus.STOPPED_BY_PHONE -> stringResource(R.string.home_filter_stopped_say)
                FilterStatus.OFF_IN_SETTINGS -> stringResource(R.string.home_filter_off_say)
                FilterStatus.OTHER_VPN -> stringResource(R.string.home_filter_other_vpn_say)
                FilterStatus.PRIVATE_DNS ->
                    state.privateDnsHost?.let { stringResource(R.string.home_filter_private_dns_say_host, isolate(it)) }
                        ?: stringResource(R.string.home_filter_private_dns_say)
                // Decision 0048: calm, in the teal row. The filter itself still works.
                FilterStatus.ON -> if (state.dnsServerFailing) stringResource(R.string.home_filter_dns_failing) else null
                else -> null
            },
        button =
            when (status) {
                FilterStatus.PAUSED ->
                    RowLink(
                        stringResource(R.string.action_turn_back_on),
                        actions.resumeFilter,
                        stringResource(R.string.home_turn_back_on_filter_desc),
                    )
                FilterStatus.NOT_SET_UP -> RowLink(stringResource(R.string.action_turn_on), actions.turnOnFilter)
                FilterStatus.STOPPED_BY_PHONE, FilterStatus.OFF_IN_SETTINGS ->
                    RowLink(stringResource(R.string.action_turn_it_back_on), actions.turnOnFilter)
                FilterStatus.OTHER_VPN -> RowLink(stringResource(R.string.home_filter_other_vpn_action), actions.turnOnFilter)
                FilterStatus.PRIVATE_DNS -> RowLink(stringResource(R.string.home_filter_private_dns_action), actions.openPrivateDns)
                else -> null
            },
        links =
            when {
                status == FilterStatus.STOPPED_BY_PHONE -> listOf(why)
                status == FilterStatus.NOT_SET_UP -> emptyList()
                status == FilterStatus.ON && state.dnsServerFailing ->
                    listOf(ignoredLink, RowLink(stringResource(R.string.settings_dns), navigation.openDnsServer))
                else -> listOf(ignoredLink)
            },
    )
}

@Composable
private fun ShieldRow(
    state: HomeUiState,
    actions: HomeActions,
    navigation: HomeNavigation,
    openPause: () -> Unit,
) {
    val status = state.shield
    val ignoredLink =
        RowLink(
            if (state.shieldIgnoredApps > 0) {
                stringResource(R.string.home_apps_ignored_count, state.shieldIgnoredApps)
            } else {
                stringResource(R.string.home_apps_ignored)
            },
            navigation.openShieldIgnored,
            stringResource(R.string.settings_allowlist),
        )
    FeatureRow(
        tag = SHIELD_ROW_TAG,
        icon = GhaddIcons.Screen,
        title = stringResource(R.string.home_shield),
        status =
            when (status) {
                ShieldRowStatus.ON ->
                    // Decision 0059: with Hide people while scrolling off, whom it hides, and only at risky moments.
                    state.choice?.let { stringResource(if (state.hidePeople) it.onLabel() else it.riskyOnLabel()) }
                        ?: stringResource(R.string.status_on)
                ShieldRowStatus.LOADING -> stringResource(R.string.home_shield_loading)
                ShieldRowStatus.PAUSED -> pausedText(state.shieldPausedUntil)
                ShieldRowStatus.NOT_SET_UP -> stringResource(R.string.feature_not_set_up)
                ShieldRowStatus.OFF_IN_SETTINGS -> stringResource(R.string.home_shield_off)
                ShieldRowStatus.NO_MODELS -> stringResource(R.string.home_shield_no_models)
            },
        tone = status.tone,
        onOpen = navigation.openSettings,
        pauseDescription = stringResource(R.string.pause_title_shield),
        onPause = openPause.takeIf { status.tone == Tone.ON },
        say =
            when (status) {
                ShieldRowStatus.NOT_SET_UP -> stringResource(R.string.home_shield_not_set_up_say)
                ShieldRowStatus.OFF_IN_SETTINGS -> stringResource(R.string.home_shield_off_say)
                ShieldRowStatus.NO_MODELS -> stringResource(R.string.home_shield_no_models_say)
                else -> null
            },
        button =
            when (status) {
                ShieldRowStatus.PAUSED ->
                    RowLink(
                        stringResource(R.string.action_turn_back_on),
                        actions.resumeShield,
                        stringResource(R.string.home_turn_back_on_shield_desc),
                    )
                ShieldRowStatus.NOT_SET_UP -> RowLink(stringResource(R.string.action_turn_on), actions.turnOnShield)
                ShieldRowStatus.OFF_IN_SETTINGS -> RowLink(stringResource(R.string.action_turn_it_back_on), actions.turnOnShield)
                ShieldRowStatus.NO_MODELS -> RowLink(stringResource(R.string.home_shield_no_models_action), actions.getLatestVersion)
                else -> null
            },
        links =
            when (status) {
                ShieldRowStatus.OFF_IN_SETTINGS -> listOf(RowLink(stringResource(R.string.home_why), navigation.openKeepRunning))
                ShieldRowStatus.NOT_SET_UP -> emptyList()
                else -> listOf(ignoredLink)
            },
    )
}

@Composable
private fun pausedText(until: Long?): String =
    if (until == null) {
        stringResource(R.string.home_paused_manual)
    } else {
        stringResource(R.string.home_paused_until, isolate(formatClockTime(until, uiLocale())))
    }

/**
 * One part on Home. Teal: a small Pause button at the top. Grey: "Turn back on" below. Amber: what
 * it means, then the one fix. Tapping the name opens Settings.
 */
@Composable
private fun FeatureRow(
    tag: String,
    icon: ImageVector,
    title: String,
    status: String,
    tone: Tone,
    onOpen: () -> Unit,
    pauseDescription: String,
    onPause: (() -> Unit)?,
    say: String?,
    button: RowLink?,
    links: List<RowLink>,
) {
    val colors = statusColors
    val (container, border) =
        when (tone) {
            Tone.ON -> MaterialTheme.colorScheme.surfaceContainerLowest to MaterialTheme.colorScheme.outlineVariant
            Tone.PAUSED -> colors.offSoft to MaterialTheme.colorScheme.outlineVariant
            Tone.ATTENTION -> colors.amberSoft to colors.amberLine
        }
    val (iconBack, iconInk) =
        when (tone) {
            Tone.ON -> colors.soft to MaterialTheme.colorScheme.primary
            Tone.PAUSED -> colors.offContainer to colors.off
            Tone.ATTENTION -> colors.amberContainer to colors.amber
        }
    val linkColor = if (tone == Tone.ATTENTION) colors.amber else MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clip(shape)
            .background(container)
            .border(1.dp, border, shape)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = MinTouchTarget)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpen),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(iconBack),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = null, tint = iconInk) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        status,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (tone == Tone.ON) FontWeight.Normal else FontWeight.SemiBold,
                        color =
                            when (tone) {
                                Tone.ON -> MaterialTheme.colorScheme.onSurfaceVariant
                                Tone.PAUSED -> MaterialTheme.colorScheme.onSurface
                                Tone.ATTENTION -> colors.amberInk
                            },
                    )
                }
            }
            if (onPause != null) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onPause,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = pauseDescription },
                ) {
                    Icon(GhaddIcons.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_pause))
                }
            }
        }
        if (say != null) {
            Text(say, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 10.dp))
        }
        if (button != null) {
            val amber = tone == Tone.ATTENTION
            Button(
                onClick = button.onClick,
                colors =
                    if (amber) {
                        ButtonDefaults.buttonColors(containerColor = colors.amber, contentColor = colors.onAmber)
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .heightIn(min = MinTouchTarget)
                        .then(button.description?.let { d -> Modifier.semantics { contentDescription = d } } ?: Modifier),
            ) {
                if (tone == Tone.PAUSED) {
                    Icon(GhaddIcons.Play, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(button.text)
            }
        }
        if (links.isNotEmpty()) {
            HorizontalDivider(
                Modifier.padding(top = 10.dp),
                color =
                    if (tone ==
                        Tone.ATTENTION
                    ) {
                        colors.amberLine
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
            )
            FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                links.forEach { link -> LinkButton(link, linkColor) }
            }
        }
    }
}

@Composable
private fun LinkButton(
    link: RowLink,
    color: Color,
) {
    TextButton(
        onClick = link.onClick,
        contentPadding = PaddingValues(horizontal = 4.dp),
        modifier = link.description?.let { d -> Modifier.semantics { contentDescription = d } } ?: Modifier,
    ) {
        Text(link.text, color = color, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * The last app the shield saw, with "Wrong cover?" and "Let the shield ignore <app>" (item 5).
 * "Someone was missed?" stays here also with no app to name.
 */
@Composable
private fun LastAppCard(
    state: HomeUiState,
    actions: HomeActions,
    navigation: HomeNavigation,
    openMissed: () -> Unit,
) {
    // Only while the shield works: "Wrong cover?" means nothing while it is paused or off.
    val app = state.lastApp.takeIf { state.shield == ShieldRowStatus.ON || state.shield == ShieldRowStatus.LOADING }
    if (app == null && !state.missedOffered) return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        val color = MaterialTheme.colorScheme.primary
        val missedLink: @Composable () -> Unit = {
            if (state.missedOffered) LinkButton(RowLink(stringResource(R.string.missed_link), openMissed), color)
        }
        if (app == null) {
            missedLink()
            return@Column
        }
        val name = isolate(app.label)
        var noted by rememberSaveable(app.packageName) { mutableStateOf(false) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(app, Modifier.testTag(LAST_APP_TILE_TAG), size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Hint(stringResource(R.string.home_last_app, name))
        }
        if (noted && !state.lastAppIgnored) Hint(stringResource(R.string.wrong_cover_noted, name), Modifier.padding(top = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.lastAppIgnored) {
                Text(
                    stringResource(R.string.home_shield_app_allowed, name),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                LinkButton(
                    RowLink(
                        stringResource(R.string.action_manage),
                        navigation.openShieldIgnored,
                        stringResource(R.string.settings_allowlist),
                    ),
                    color,
                )
                missedLink()
            } else {
                if (!noted) {
                    LinkButton(
                        RowLink(
                            stringResource(R.string.home_wrong_cover),
                            {
                                actions.reportWrongCover()
                                noted = true
                            },
                            stringResource(R.string.home_wrong_cover_desc, name),
                        ),
                        color,
                    )
                }
                missedLink()
                TextButton(onClick = actions.ignoreLastApp, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    AppIcon(app, Modifier.testTag(LAST_APP_TILE_TAG), size = 20.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.home_shield_allow_app, name), color = color, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** "The shield now ignores Gmail. Undo · Manage", for a few seconds. */
@Composable
private fun IgnoredBar(
    app: AppEntry,
    actions: HomeActions,
    navigation: HomeNavigation,
) {
    LaunchedEffect(app) {
        delay(IGNORED_BAR_MILLIS)
        actions.dismissIgnoredBar()
    }
    Surface(
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shape = RoundedCornerShape(12.dp),
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp)
                .testTag(IGNORED_BAR_TAG),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_ignored_bar, isolate(app.label)),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(
                onClick = actions.undoIgnore,
            ) { Text(stringResource(R.string.action_undo), color = MaterialTheme.colorScheme.inversePrimary) }
            TextButton(onClick = {
                actions.dismissIgnoredBar()
                navigation.openShieldIgnored()
            }) { Text(stringResource(R.string.action_manage), color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}

/** How long the "ignores" bar stays. */
const val IGNORED_BAR_MILLIS = 8_000L

/** Shown for the first moment after opening, until the real state arrives. Calm, never amber. */
@Composable
private fun LoadingHome() {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
        Text(stringResource(R.string.home_loading), style = MaterialTheme.typography.bodyLarge)
    }
}

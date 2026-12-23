package com.ghadd.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.shield.InMemoryWrongCoverLog
import com.ghadd.app.shield.WrongCoverLog
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGate
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.settings.SENSITIVITY_STOPS
import com.ghadd.app.ui.settings.sensitivityStop
import com.ghadd.core.model.asRun
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration

/** The three colours of Home (decision 0045): teal on, grey paused by you, amber needs attention. */
enum class Tone { ON, PAUSED, ATTENTION }

/** What the site filter row says. Each one has one colour and one button. */
enum class FilterStatus(
    val tone: Tone,
) {
    ON(Tone.ON),
    STARTING(Tone.ON),

    /** On, before the first list download: only safe search and the built-in rules work (decision 0023). */
    GETTING_LISTS(Tone.ON),
    PAUSED(Tone.PAUSED),

    /** Never turned on, for example skipped in first run. */
    NOT_SET_UP(Tone.ATTENTION),

    /** The user wants it on, but the phone stopped it (decision 0038). */
    STOPPED_BY_PHONE(Tone.ATTENTION),

    /** Switched off in Android's VPN settings, or the VPN prompt was refused. */
    OFF_IN_SETTINGS(Tone.ATTENTION),
    OTHER_VPN(Tone.ATTENTION),

    /** Private DNS sends lookups around the filter. */
    PRIVATE_DNS(Tone.ATTENTION),
}

/** What the screen shield row says. */
enum class ShieldRowStatus(
    val tone: Tone,
) {
    ON(Tone.ON),
    LOADING(Tone.ON),
    PAUSED(Tone.PAUSED),
    NOT_SET_UP(Tone.ATTENTION),
    OFF_IN_SETTINGS(Tone.ATTENTION),
    NO_MODELS(Tone.ATTENTION),
}

data class HomeUiState(
    val filter: FilterStatus = FilterStatus.NOT_SET_UP,
    /** End of the filter's pause, or null for a pause until the user turns it back on. */
    val filterPausedUntil: Long? = null,
    /** Host of Android's Private DNS, when known. */
    val privateDnsHost: String? = null,
    val shield: ShieldRowStatus = ShieldRowStatus.NOT_SET_UP,
    /** End of the shield's pause, or null for a pause until the user turns it back on. */
    val shieldPausedUntil: Long? = null,
    /** Whom the shield hides, once onboarding saved it. */
    val choice: HideChoice? = null,
    /** False when Hide people while scrolling is off: people are hidden at risky moments only (decision 0059). */
    val hidePeople: Boolean = true,
    val filterIgnoredApps: Int = 0,
    val shieldIgnoredApps: Int = 0,
    /** The last app the shield watched, for "Let the shield ignore". Null when unknown or not a launcher app. */
    val lastApp: AppEntry? = null,
    val lastAppIgnored: Boolean = false,
    /** True until settings and the filter and shield states first arrive, so Home never flashes a false "needs attention". */
    val loading: Boolean = false,
    /** The user's own DNS server keeps failing, so Cloudflare answers for now (decision 0048). A calm line, not amber. */
    val dnsServerFailing: Boolean = false,
    val safetyCheckFirst: Boolean = false,
    /** The Sensitivity position, an index in [SENSITIVITY_STOPS]. The last one hides the most. */
    val sensitivityStop: Int = 0,
) {
    /** "Someone was missed?": the shield works now, and there is a gender check that can miss. Off or paused explains the miss itself. */
    val missedOffered: Boolean
        get() =
            choice != null &&
                choice != HideChoice.ALL &&
                (shield == ShieldRowStatus.ON || shield == ShieldRowStatus.LOADING)

    /** The headline follows one rule: amber wins, then grey, then teal. */
    val headline: Tone
        get() =
            when {
                filter.tone == Tone.ATTENTION || shield.tone == Tone.ATTENTION -> Tone.ATTENTION
                filter.tone == Tone.PAUSED || shield.tone == Tone.PAUSED -> Tone.PAUSED
                else -> Tone.ON
            }
}

/** Which part a pause sheet is for. */
enum class Feature { FILTER, SHIELD }

class HomeViewModel(
    private val settings: SettingsStore,
    private val protection: ProtectionController,
    private val shield: ShieldStatus,
    private val environment: SystemEnvironment,
    private val apps: InstalledApps,
    private val prefs: AppPrefs,
    private val wrongCovers: WrongCoverLog = InMemoryWrongCoverLog(),
    /** Decision 0011 fallback: false in a build that may not cover ads. Hide people then stays on. */
    private val adCoverAllowed: Boolean = true,
    private val reports: DebugReports? = null,
) : ViewModel() {
    /** Turn on and the fixes pass through the disclosures first (decisions 0026, 0040). */
    val disclosures = DisclosureGate(prefs)

    private data class Env(
        val privateDns: PrivateDnsMode,
        val otherVpn: Boolean,
    )

    private val env = MutableStateFlow(readEnv())

    /** The app just ignored, for the "Undo · Manage" bar. Null when the bar is gone. */
    private val justIgnored = MutableStateFlow<AppEntry?>(null)
    val ignoredBar: StateFlow<AppEntry?> = justIgnored.asStateFlow()

    /** "Someone was missed?" offers a report: reports are on and the last minute has a capture (decision 0046). */
    private val mutableCanReport = MutableStateFlow(false)
    val canReport: StateFlow<Boolean> = mutableCanReport.asStateFlow()

    // Only launcher apps can be ignored (decision 0026), so others get no quick action.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val lastApp: Flow<AppEntry?> =
        shield.lastApp.mapLatest { pkg -> pkg?.let { apps.launchable().firstOrNull { app -> app.packageName == it } } }

    val state: StateFlow<HomeUiState> =
        combine(
            settings.settings,
            combine(protection.vpnState, protection.vpnDetails, ::Pair),
            combine(shield.state, lastApp, ::Pair),
            env,
            prefs.state,
        ) { s, (vpn, details), (shieldState, last), e, p ->
            HomeUiState(
                filter = filterStatus(vpn, details, e, p.filterSetUp),
                filterPausedUntil = details.pausedUntilMillis.takeIf { vpn == VpnState.PAUSED },
                privateDnsHost = details.privateDnsHostname,
                shield = shieldStatus(shieldState, p.shieldSetUp),
                shieldPausedUntil = (shieldState as? ShieldState.PausedByUser)?.untilMillis,
                choice = s?.let(HideChoice::of),
                hidePeople = s?.asRun(environment.sdkInt >= COVER_FIRST_MIN_SDK, adCoverAllowed)?.hidePeople != false,
                filterIgnoredApps = s?.filterBypassApps?.size ?: 0,
                shieldIgnoredApps = s?.shieldAllowlist?.size ?: 0,
                lastApp = last,
                lastAppIgnored = last != null && s?.shieldAllowlist.orEmpty().contains(last.packageName),
                dnsServerFailing = details.dnsServerFailing && s?.dnsServer != null,
                safetyCheckFirst = s?.safetyCheckFirstEffective == true,
                sensitivityStop = s?.let { sensitivityStop(it.hideThreshold) } ?: 0,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState(loading = true))

    init {
        refresh()
        // Remember that each part ran once, so a later stop reads as "off", not "not set up".
        viewModelScope.launch {
            combine(protection.vpnState, shield.accessibilityEnabled, ::Pair).collect { (vpn, shieldOn) ->
                val filterOn = vpn == VpnState.RUNNING || vpn == VpnState.PAUSED
                val now = prefs.state.value
                if ((filterOn && !now.filterSetUp) || (shieldOn && !now.shieldSetUp)) {
                    prefs.update { it.copy(filterSetUp = it.filterSetUp || filterOn, shieldSetUp = it.shieldSetUp || shieldOn) }
                }
            }
        }
    }

    /**
     * Re-reads the phone's state. Call when the screen comes back to the foreground. Also brings
     * the filter back if Android stopped it while the user wanted it on (decision 0038).
     */
    fun refresh() {
        protection.restoreIfWanted()
        env.value = readEnv()
    }

    /** "Turn on", "Turn it back on" or "Use Ghadd's filter": the VPN disclosure if not agreed yet, then the VPN prompt. */
    fun turnOnFilter() = disclosures.request(Disclosure.VPN)

    /** Call after the system VPN prompt returned OK. */
    fun startProtection() {
        protection.startVpn()
        prefs.update { it.copy(filterSetUp = true) }
    }

    /** Pauses the filter for [duration], or until [resumeFilter] when null. */
    fun pauseFilter(duration: Duration?) = protection.pauseVpn(duration)

    fun resumeFilter() = protection.resumeVpn()

    /** "Turn on" or "Turn it back on" for the shield: the disclosure if not agreed yet, then accessibility settings. */
    fun turnOnShield() = disclosures.request(Disclosure.SHIELD)

    /** Pauses the shield for [duration], or until [resumeShield] when null. */
    fun pauseShield(duration: Duration?) = shield.pause(duration)

    fun resumeShield() = shield.resume()

    fun pause(
        feature: Feature,
        duration: Duration?,
    ) = if (feature == Feature.FILTER) pauseFilter(duration) else pauseShield(duration)

    /** "Let the shield ignore <app>", then the "Undo · Manage" bar. */
    fun ignoreLastApp() {
        val app = state.value.lastApp ?: return
        setIgnored(app, true)
        justIgnored.value = app
    }

    /** Undo on the bar. */
    fun undoIgnore() {
        val app = justIgnored.value ?: return
        setIgnored(app, false)
        justIgnored.value = null
    }

    fun dismissIgnoredBar() {
        justIgnored.value = null
    }

    /** "Wrong cover?" for the last app: a local count only (decision 0036). */
    fun reportWrongCover() {
        state.value.lastApp?.let { wrongCovers.record(it.packageName) }
    }

    /** Call when "Someone was missed?" opens. */
    fun checkCanReport() {
        viewModelScope.launch { mutableCanReport.value = reports?.hasRecentCaptures() == true }
    }

    /** Saves the last minute as a report, then runs [open] to show it. Nothing is sent. */
    fun saveReport(open: () -> Unit) {
        viewModelScope.launch {
            reports?.reportMiss()
            open()
        }
    }

    fun turnOnSafetyCheckFirst() {
        viewModelScope.launch { settings.update { it.copy(safetyCheckFirst = true) } }
    }

    /** One Sensitivity stop toward hiding more, stored as the slider stores it. */
    fun hideMore() {
        viewModelScope.launch {
            settings.update {
                val next = (sensitivityStop(it.hideThreshold) + 1).coerceAtMost(SENSITIVITY_STOPS.lastIndex)
                it.copy(hideSensitivity = SENSITIVITY_STOPS[next], hideSensitivityChosen = true)
            }
        }
    }

    private fun setIgnored(
        app: AppEntry,
        ignored: Boolean,
    ) {
        viewModelScope.launch {
            settings.update {
                it.copy(shieldAllowlist = if (ignored) it.shieldAllowlist + app.packageName else it.shieldAllowlist - app.packageName)
            }
        }
    }

    private fun readEnv() = Env(environment.privateDnsMode(), environment.vpnNetworkActive())

    private fun filterStatus(
        vpn: VpnState,
        details: VpnDetails,
        e: Env,
        setUp: Boolean,
    ): FilterStatus {
        val active = vpn == VpnState.RUNNING || vpn == VpnState.STARTING || vpn == VpnState.PAUSED
        return when {
            vpn == VpnState.REPLACED || (!active && e.otherVpn) -> FilterStatus.OTHER_VPN
            vpn == VpnState.PAUSED -> FilterStatus.PAUSED
            active && (details.privateDnsHostname != null || e.privateDns == PrivateDnsMode.SPECIFIC_PROVIDER) -> FilterStatus.PRIVATE_DNS
            vpn == VpnState.STARTING -> FilterStatus.STARTING
            vpn == VpnState.RUNNING -> if (details.listsLoaded == 0) FilterStatus.GETTING_LISTS else FilterStatus.ON
            details.interrupted -> FilterStatus.STOPPED_BY_PHONE
            !setUp -> FilterStatus.NOT_SET_UP
            else -> FilterStatus.OFF_IN_SETTINGS
        }
    }

    private fun shieldStatus(
        shieldState: ShieldState,
        setUp: Boolean,
    ): ShieldRowStatus =
        when (shieldState) {
            // Paused here means our own app is in front, or the screen is off: the shield is on.
            ShieldState.Paused -> ShieldRowStatus.ON
            is ShieldState.Running -> if (shieldState.modelsReady) ShieldRowStatus.ON else ShieldRowStatus.LOADING
            is ShieldState.PausedByUser -> ShieldRowStatus.PAUSED
            ShieldState.ModelsMissing -> ShieldRowStatus.NO_MODELS
            ShieldState.Disabled -> if (setUp) ShieldRowStatus.OFF_IN_SETTINGS else ShieldRowStatus.NOT_SET_UP
        }
}

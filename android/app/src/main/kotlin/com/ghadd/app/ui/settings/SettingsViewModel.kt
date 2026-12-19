package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.withChoice
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.language.LanguageSetting
import com.ghadd.app.ui.theme.ThemeChoice
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

data class SettingsUiState(
    /** Null until onboarding saved the first settings. */
    val settings: FilterSettings? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val theme: ThemeChoice = ThemeChoice.SYSTEM,
    /** Categories with a block list on, in list order. Null before the first download. */
    val enabledCategories: List<String>? = null,
    /** "Help improve detection" (decision 0046): the user's choice, else the build's default. */
    val keepReports: Boolean = false,
    val reportCount: Int = 0,
    /** The user's DNS server keeps failing, so Cloudflare answers for now (decision 0048). */
    val dnsServerFailing: Boolean = false,
    /** Decision 0055: one gender-model run on this phone, in ms. Null until the shield's models are open. */
    val genderModelMillis: Long? = null,
)

/**
 * The five stops of the Sensitivity slider in slider order: "Hide less" (0.90) at the start,
 * "Hide more" (0.50) at the end (decisions 0044, 0045, item 13). Stored values keep their meaning.
 */
val SENSITIVITY_STOPS: List<Float> = listOf(0.90f, 0.80f, 0.70f, 0.60f, 0.50f)

/** The slider position (index in [SENSITIVITY_STOPS]) nearest to the threshold [value]. */
fun sensitivityStop(value: Float): Int = SENSITIVITY_STOPS.indices.minBy { abs(SENSITIVITY_STOPS[it] - value) }

/** Settings, grouped by feature (Direction B, decision 0045). Every change goes to the settings store. */
class SettingsViewModel(
    private val store: SettingsStore,
    private val catalog: ListCatalog? = null,
    private val distribution: Distribution = Distribution.PLAY,
    private val adListsAllowed: Boolean = false,
    private val languages: LanguageSetting = InMemoryLanguageSetting(),
    /** Android's version, for the note on cover-first (decision 0009). */
    val sdkInt: Int = 34,
    private val reports: DebugReports? = null,
    /** For "Pause the shield" when the user would switch off every part (decision 0047). */
    private val shield: ShieldStatus? = null,
    /** Decision 0011 fallback: false in a build that may not cover ads. Its ad rows are hidden. */
    val adCoverAllowed: Boolean = true,
    /** The filter's facts, for the DNS server row (decision 0048). */
    vpnDetails: Flow<VpnDetails> = flowOf(VpnDetails()),
    /** Where the look is stored. Null in tests that do not care. */
    private val appPrefs: AppPrefs? = null,
    /** Applies the night mode to the running app, for example `AppCompatDelegate::setDefaultNightMode`. */
    private val applyNightMode: (Int) -> Unit = {},
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)
    private val testBuild = reports?.testBuild ?: false

    /** True while the "The shield would do nothing" dialog shows (decision 0047). */
    private val nothingLeft = MutableStateFlow(false)
    val askPauseInstead: StateFlow<Boolean> = nothingLeft.asStateFlow()

    /** Cover-first needs Android 14 (decisions 0005, 0009). */
    val coverFirstSupported: Boolean get() = sdkInt >= COVER_FIRST_MIN_SDK

    /** The ad cover is cover-first, and this build must allow it (decision 0011). */
    val adsCanBeCovered: Boolean get() = adCoverAllowed && coverFirstSupported

    /** The settings as this build runs them (decision 0011 fallback). Changes still go to the stored ones. */
    val state: StateFlow<SettingsUiState> =
        combine(
            store.settings,
            languages.current,
            manifest,
            reports?.reports ?: flowOf(emptyList()),
            combine(
                vpnDetails,
                appPrefs?.state?.map { it.themeChoice } ?: flowOf(ThemeChoice.SYSTEM),
                shield?.genderModelMillis ?: flowOf(null),
                ::Triple,
            ),
        ) { s, lang, m, saved, (details, theme, genderMillis) ->
            SettingsUiState(
                s?.withAdCoverAllowed(adCoverAllowed),
                lang,
                theme,
                m?.let { enabledCategories(it, s) },
                keepReports = s?.keepsReports(testBuild) ?: testBuild,
                reportCount = saved.size,
                dnsServerFailing = details.dnsServerFailing,
                genderModelMillis = genderMillis,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState())

    init {
        viewModelScope.launch { manifest.value = catalog?.manifest() }
    }

    fun setChoice(choice: HideChoice) = change { it.withChoice(choice) }

    /** Stores the nearest of the five stops and marks it as the user's choice (item 17). */
    fun setSensitivity(value: Float) =
        change { it.copy(hideSensitivity = SENSITIVITY_STOPS[sensitivityStop(value)], hideSensitivityChosen = true) }

    fun setShieldMode(mode: ShieldMode) = change { it.copy(shieldMode = mode) }

    fun setCloseButtonDelay(delay: CloseButtonDelay) = change { it.copy(closeButtonDelay = delay) }

    fun setYouTube(level: YouTubeRestriction) = change { it.copy(youTubeRestriction = level) }

    fun setCoverProtectedScreens(cover: Boolean) = change { it.copy(coverProtectedScreens = cover) }

    // Advanced shield settings (decision 0047).

    /** Off is refused while nothing else would be left on: the dialog offers a pause instead. */
    fun setHidePeople(on: Boolean) = changePart { it.copy(hidePeople = on) }

    /** Off is refused while Hide people is off: the dialog offers a pause instead. */
    fun setCoverAds(on: Boolean) = changePart { it.copy(coverAds = on) }

    fun setAdWithNobody(choice: AdWithNobody) = change { it.copy(adWithNobody = choice) }

    fun setAdCloseHole(on: Boolean) = change { it.copy(adCloseHole = on) }

    fun setAdCornerPeek(on: Boolean) = change { it.copy(adCornerPeek = on) }

    fun setCoverFirstSponsored(on: Boolean) = change { it.copy(coverFirstSponsored = on) }

    fun setCoverFirstShortVideoStart(on: Boolean) = change { it.copy(coverFirstShortVideoStart = on) }

    /** Decision 0053: a flip is the user's choice, kept whatever the mode. */
    fun setSafetyCheckFirst(on: Boolean) = change { it.copy(safetyCheckFirst = on) }

    /** Decision 0055: Automatic, On or Off. */
    fun setLightMode(mode: LightMode) = change { it.copy(lightMode = mode) }

    /** Decision 0055: a flip is the user's choice, kept whatever the mode. */
    fun setCoverRest(on: Boolean) = change { it.copy(coverRest = on) }

    /** Decision 0058: the floating pause button. On also brings back a button the user dragged to the X. */
    fun setPauseButton(on: Boolean) = change { it.withPauseButton(on) }

    /** "Reset screen shield settings" (decision 0054). The shield's pause is not a setting, so it stays. */
    fun resetShield(clearLists: Boolean) = change { it.resetShield(clearLists) }

    /** "Reset site filter settings" (decision 0054). The Recent activity list stays. */
    fun resetSiteFilter(clearLists: Boolean) = change { it.resetSiteFilter(clearLists) }

    /** "Pause the shield": the pause until the user turns it back on (decision 0045). Both switches stay on. */
    fun pauseInstead() {
        nothingLeft.value = false
        shield?.pause(null)
    }

    /** "Keep it on". */
    fun keepOn() {
        nothingLeft.value = false
    }

    /** Applies [transform] unless the shield would then do nothing: no people to hide, no ad it can cover. */
    private fun changePart(transform: (FilterSettings) -> FilterSettings) {
        viewModelScope.launch {
            store.update { current ->
                val next = transform(current)
                if (next.hidePeople || (next.coverAds && adsCanBeCovered)) {
                    next
                } else {
                    nothingLeft.value = true
                    current
                }
            }
        }
    }

    fun setLanguage(language: AppLanguage) = languages.set(language)

    /** Stores the look, then applies it. AppCompat recreates the screen at once. */
    fun setTheme(choice: ThemeChoice) {
        appPrefs?.update { it.copy(themeChoice = choice) }
        applyNightMode(choice.nightMode)
    }

    /** "Help improve detection" (decision 0046). Off wipes the buffer and every report. */
    fun setKeepReports(on: Boolean) = change { it.copy(keepReports = on) }

    private fun change(transform: (FilterSettings) -> FilterSettings) {
        viewModelScope.launch { store.update(transform) }
    }

    private fun enabledCategories(
        m: Manifest,
        settings: FilterSettings?,
    ): List<String> =
        m
            .listsFor(distribution)
            .filter { it.kind == ListKind.BLOCK && it.category != CATEGORY_APPS }
            .filter { adListsAllowed || it.category != CATEGORY_ADS }
            .filter { settings?.listOverrides?.get(it.id) ?: it.isDefaultOn(distribution) }
            .map { it.category }
            .distinct()
}

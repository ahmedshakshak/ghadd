package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.withChoice
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.language.LanguageSetting
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

data class SettingsUiState(
    /** Null until onboarding saved the first settings. */
    val settings: FilterSettings? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    /** Categories with a block list on, in list order. Null before the first download. */
    val enabledCategories: List<String>? = null,
    /** "Help improve detection" (decision 0046): the user's choice, else the build's default. */
    val keepReports: Boolean = false,
    val reportCount: Int = 0,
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
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)
    private val testBuild = reports?.testBuild ?: false

    val state: StateFlow<SettingsUiState> =
        combine(store.settings, languages.current, manifest, reports?.reports ?: flowOf(emptyList())) { s, lang, m, saved ->
            SettingsUiState(
                s,
                lang,
                m?.let { enabledCategories(it, s) },
                keepReports = s?.keepsReports(testBuild) ?: testBuild,
                reportCount = saved.size,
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

    fun setLanguage(language: AppLanguage) = languages.set(language)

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

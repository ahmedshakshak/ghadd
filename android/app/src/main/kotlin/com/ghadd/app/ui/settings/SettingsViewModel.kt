package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

data class SettingsUiState(
    /** Null until onboarding saved the first settings. */
    val settings: FilterSettings? = null,
    val language: AppLanguage = AppLanguage.SYSTEM,
    /** Categories with a block list on, in list order. Null before the first download. */
    val enabledCategories: List<String>? = null,
)

/** The five stops of the Sensitivity slider, "Hide more" to "Hide less" (decisions 0044, 0045). */
val SENSITIVITY_STOPS: List<Float> = listOf(0.50f, 0.60f, 0.70f, 0.80f, 0.90f)

/** The stop nearest to [value]. */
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
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)

    val state: StateFlow<SettingsUiState> =
        combine(store.settings, languages.current, manifest) { s, lang, m ->
            SettingsUiState(s, lang, m?.let { enabledCategories(it, s) })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsUiState())

    init {
        viewModelScope.launch { manifest.value = catalog?.manifest() }
    }

    fun setChoice(choice: HideChoice) = change { it.withChoice(choice) }

    /** Stores the nearest of the five stops. */
    fun setSensitivity(value: Float) = change { it.copy(hideSensitivity = SENSITIVITY_STOPS[sensitivityStop(value)]) }

    fun setShieldMode(mode: ShieldMode) = change { it.copy(shieldMode = mode) }

    fun setCloseButtonDelay(delay: CloseButtonDelay) = change { it.copy(closeButtonDelay = delay) }

    fun setYouTube(level: YouTubeRestriction) = change { it.copy(youTubeRestriction = level) }

    fun setCoverProtectedScreens(cover: Boolean) = change { it.copy(coverProtectedScreens = cover) }

    fun setLanguage(language: AppLanguage) = languages.set(language)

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

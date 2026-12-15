package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.withChoice
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val store: SettingsStore,
) : ViewModel() {
    /** Null until onboarding saved the first settings. */
    val state: StateFlow<FilterSettings?> = store.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setChoice(choice: HideChoice) = change { it.withChoice(choice) }

    fun setShieldMode(mode: ShieldMode) = change { it.copy(shieldMode = mode) }

    fun setCloseButtonDelay(delay: CloseButtonDelay) = change { it.copy(closeButtonDelay = delay) }

    fun setYouTube(level: YouTubeRestriction) = change { it.copy(youTubeRestriction = level) }

    fun setCoverProtectedScreens(cover: Boolean) = change { it.copy(coverProtectedScreens = cover) }

    private fun change(transform: (FilterSettings) -> FilterSettings) {
        viewModelScope.launch { store.update(transform) }
    }
}

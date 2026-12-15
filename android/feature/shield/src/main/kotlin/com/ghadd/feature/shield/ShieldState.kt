package com.ghadd.feature.shield

import com.ghadd.core.model.ShieldMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the shield is doing, for the app's status screen. */
sealed interface ShieldState {
    /** The accessibility service is off, or the app does not implement [ShieldHost]. */
    data object Disabled : ShieldState

    /** Watching the screen. [modelsReady] is false while the models load. */
    data class Running(
        val mode: ShieldMode,
        val modelsReady: Boolean,
    ) : ShieldState

    /** No usable detection models. The app should say so; the shield hides nothing. */
    data object ModelsMissing : ShieldState

    /** Not working right now: screen off, an allowlisted app in front, or onboarding not done. */
    data object Paused : ShieldState
}

/** Process-wide shield status. The service writes it; the app reads [state]. */
object ShieldStatus {
    private val mutableState = MutableStateFlow<ShieldState>(ShieldState.Disabled)

    val state: StateFlow<ShieldState> = mutableState.asStateFlow()

    internal fun set(state: ShieldState) {
        mutableState.value = state
    }
}

package com.ghadd.app.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGate
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.common.withChoice
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.language.LanguageSetting
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * First run, Direction A (decision 0045): four screens. Each disclosure comes just before its
 * Android step, and only its Agree opens that step (decisions 0026, 0040).
 */
enum class OnboardingStep {
    /** Language switch and whom to hide. */
    WELCOME,

    /** The site filter disclosure. Agree asks for notifications, then the VPN. */
    FILTER,

    /** The screen shield disclosure. Agree opens Android's accessibility settings. */
    SHIELD,

    /** Where each part stands. */
    DONE,
}

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val choice: HideChoice? = null,
    val vpnState: VpnState = VpnState.STOPPED,
    val shieldEnabled: Boolean = false,
    /** Android settings opened from screen 3, and the shield is not on yet. */
    val awaitingShield: Boolean = false,
    /** The user came to a disclosure from Done's "Turn on": the step returns to Done. */
    val fromDone: Boolean = false,
    val finished: Boolean = false,
    /** The stored settings, for Done's two lines. */
    val settings: FilterSettings? = null,
) {
    /** A person can show before the cover. Not for All people, nor with Safety check first on. */
    val slipHint: Boolean
        get() = shieldEnabled && settings != null && HideChoice.of(settings) != HideChoice.ALL && !settings.safetyCheckFirstEffective

    val pauseButtonHint: Boolean get() = shieldEnabled && settings?.pauseButtonShown == true

    val filterOn: Boolean get() = vpnState == VpnState.RUNNING || vpnState == VpnState.STARTING
}

class OnboardingViewModel(
    private val settings: SettingsStore,
    private val prefs: AppPrefs,
    private val protection: ProtectionController,
    shield: ShieldStatus,
    private val languages: LanguageSetting = InMemoryLanguageSetting(),
    /** The maker of this phone, for the battery tip on Done. */
    val brand: OemBrand = OemBrand.OTHER,
    /** Brings Ghadd to the front once the shield is on (Android settings are in front then). */
    private val returnToApp: () -> Unit = {},
) : ViewModel() {
    /** Every system step passes through here, after its Agree (decision 0040). */
    val disclosures = DisclosureGate(prefs)

    private val local = MutableStateFlow(OnboardingUiState())

    val state: StateFlow<OnboardingUiState> =
        combine(local, protection.vpnState, shield.accessibilityEnabled, settings.settings) { s, vpn, shieldOn, saved ->
            s.copy(vpnState = vpn, shieldEnabled = shieldOn, settings = saved)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, local.value)

    /** The language chosen in the app; [AppLanguage.SYSTEM] follows the phone. */
    val language: StateFlow<AppLanguage> = languages.current

    init {
        viewModelScope.launch {
            shield.accessibilityEnabled.collect { on ->
                val s = local.value
                if (on && s.step == OnboardingStep.SHIELD && s.awaitingShield) {
                    local.update { it.copy(step = OnboardingStep.DONE, awaitingShield = false, fromDone = false) }
                    returnToApp()
                }
            }
        }
    }

    fun setLanguage(language: AppLanguage) = languages.set(language)

    fun selectChoice(choice: HideChoice) {
        local.update { it.copy(choice = choice) }
    }

    /** Continue on screen 1: saves the choice, then shows the site filter disclosure. */
    fun next() {
        val s = local.value
        if (s.step != OnboardingStep.WELCOME) return
        val choice = s.choice ?: return
        viewModelScope.launch {
            val existing = settings.settings.first()
            settings.set(existing?.withChoice(choice) ?: FilterSettings(genderTarget = choice.target, hideAllPeople = choice.hideAllPeople))
            goTo(OnboardingStep.FILTER)
        }
    }

    /** The system back, or the top arrow. */
    fun back() {
        val s = local.value
        if (s.fromDone) return goTo(OnboardingStep.DONE)
        when (s.step) {
            OnboardingStep.FILTER -> goTo(OnboardingStep.WELCOME)
            OnboardingStep.SHIELD -> goTo(OnboardingStep.FILTER)
            OnboardingStep.WELCOME, OnboardingStep.DONE -> Unit
        }
    }

    /** "Agree and turn on": stores the agreement, then the screen asks Android for the VPN. */
    fun agreeFilter() = disclosures.agree(Disclosure.VPN)

    /** "Not now" on screen 2: no VPN prompt. */
    fun declineFilter() = goTo(afterFilter())

    /** Call with the result of the system VPN prompt. */
    fun onVpnPermissionResult(granted: Boolean) {
        if (granted) protection.startVpn()
        goTo(afterFilter())
    }

    /** "Agree and open settings": stores the agreement, then the screen opens accessibility settings. */
    fun agreeShield() {
        local.update { it.copy(awaitingShield = true) }
        disclosures.agree(Disclosure.SHIELD)
    }

    /** "Not now" on screen 3. */
    fun declineShield() {
        local.update { it.copy(awaitingShield = false) }
        goTo(OnboardingStep.DONE)
    }

    /** "Turn on" on Done: back to that part's disclosure, so it always comes first. */
    fun turnOnFromDone(step: OnboardingStep) {
        if (step != OnboardingStep.FILTER && step != OnboardingStep.SHIELD) return
        local.update { it.copy(step = step, fromDone = true, awaitingShield = false) }
    }

    /** "Go to Home". */
    fun finish() {
        prefs.update { it.copy(onboardingCompleted = true) }
        local.update { it.copy(finished = true) }
    }

    private fun afterFilter() = if (local.value.fromDone) OnboardingStep.DONE else OnboardingStep.SHIELD

    private fun goTo(step: OnboardingStep) {
        local.update { it.copy(step = step, fromDone = if (step == OnboardingStep.DONE) false else it.fromDone) }
    }
}

package com.ghadd.app.ui.keeprunning

import androidx.lifecycle.ViewModel
import com.ghadd.app.shield.BatteryStatus
import com.ghadd.app.shield.OemBrand
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class KeepRunningUiState(
    val brand: OemBrand,
    /** True when Ghadd is exempt from battery optimization. */
    val batteryUnrestricted: Boolean,
)

/** "Keep the shield running" (decision 0036): battery optimization and per-brand steps. */
class KeepRunningViewModel(
    private val battery: BatteryStatus,
    brand: OemBrand,
) : ViewModel() {
    private val flow = MutableStateFlow(KeepRunningUiState(brand, battery.ignoringOptimizations()))
    val state: StateFlow<KeepRunningUiState> = flow.asStateFlow()

    /** Re-reads the battery setting. Call when the screen comes back from Android settings. */
    fun refresh() {
        flow.value = flow.value.copy(batteryUnrestricted = battery.ignoringOptimizations())
    }
}

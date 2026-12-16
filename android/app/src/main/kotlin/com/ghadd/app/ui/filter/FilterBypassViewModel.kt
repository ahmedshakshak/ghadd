package com.ghadd.app.ui.filter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.BypassCandidates
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.ui.common.IgnoreListUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** "Apps the filter ignores" (decision 0032, item 8). The VPN rebuilds its tunnel when the set changes. */
class FilterBypassViewModel(
    private val store: SettingsStore,
    private val candidates: BypassCandidates,
) : ViewModel() {
    private val apps = MutableStateFlow<List<AppEntry>?>(null)
    private val query = MutableStateFlow("")

    val state: StateFlow<IgnoreListUiState> =
        combine(store.settings, apps, query) { settings, list, q ->
            IgnoreListUiState.of(list, settings?.filterBypassApps.orEmpty(), q)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, IgnoreListUiState())

    init {
        viewModelScope.launch { apps.value = candidates.apps() }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setBypassed(
        packageName: String,
        bypassed: Boolean,
    ) {
        viewModelScope.launch {
            store.update {
                it.copy(filterBypassApps = if (bypassed) it.filterBypassApps + packageName else it.filterBypassApps - packageName)
            }
        }
    }
}

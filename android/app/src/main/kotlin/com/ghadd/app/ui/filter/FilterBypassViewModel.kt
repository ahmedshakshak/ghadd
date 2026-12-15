package com.ghadd.app.ui.filter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.BypassCandidates
import com.ghadd.app.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BypassItem(
    val app: AppEntry,
    val bypassed: Boolean,
)

data class BypassUiState(
    val loading: Boolean = true,
    val query: String = "",
    val items: List<BypassItem> = emptyList(),
)

/** Apps the domain filter skips (decision 0032). The VPN rebuilds its tunnel when the set changes. */
class FilterBypassViewModel(
    private val store: SettingsStore,
    private val candidates: BypassCandidates,
) : ViewModel() {
    private val apps = MutableStateFlow<List<AppEntry>?>(null)
    private val query = MutableStateFlow("")

    val state: StateFlow<BypassUiState> =
        combine(store.settings, apps, query) { settings, list, q ->
            val bypassed = settings?.filterBypassApps.orEmpty()
            val needle = q.trim()
            BypassUiState(
                loading = list == null,
                query = q,
                items =
                    list
                        .orEmpty()
                        .filter { needle.isEmpty() || it.label.contains(needle, true) || it.packageName.contains(needle, true) }
                        .map { BypassItem(it, it.packageName in bypassed) },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, BypassUiState())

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

package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AllowlistItem(
    val app: AppEntry,
    val allowed: Boolean,
)

data class AllowlistUiState(
    val loading: Boolean = true,
    val query: String = "",
    val items: List<AllowlistItem> = emptyList(),
)

class AllowlistViewModel(
    private val store: SettingsStore,
    private val installed: InstalledApps,
) : ViewModel() {
    private val apps = MutableStateFlow<List<AppEntry>?>(null)
    private val query = MutableStateFlow("")

    val state: StateFlow<AllowlistUiState> =
        combine(store.settings, apps, query) { settings, list, q ->
            val allowed = settings?.shieldAllowlist.orEmpty()
            AllowlistUiState(
                loading = list == null,
                query = q,
                items =
                    list
                        .orEmpty()
                        .filter { q.isBlank() || it.label.contains(q.trim(), ignoreCase = true) || it.packageName.contains(q.trim(), true) }
                        .map { AllowlistItem(it, it.packageName in allowed) },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AllowlistUiState())

    init {
        viewModelScope.launch { apps.value = installed.launchable() }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setAllowed(
        packageName: String,
        allowed: Boolean,
    ) {
        viewModelScope.launch {
            store.update { it.copy(shieldAllowlist = if (allowed) it.shieldAllowlist + packageName else it.shieldAllowlist - packageName) }
        }
    }
}

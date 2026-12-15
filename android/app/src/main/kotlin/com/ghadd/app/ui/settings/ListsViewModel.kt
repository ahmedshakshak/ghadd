package com.ghadd.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ManifestList
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ListItem(
    val id: String,
    val enabled: Boolean,
    val count: Long,
    val license: String,
    val attribution: String,
)

data class ListGroup(
    val category: String,
    val items: List<ListItem>,
)

data class AppBlockItem(
    val id: String,
    val enabled: Boolean,
)

data class ListsUiState(
    val loaded: Boolean = false,
    /** True before the first download. */
    val firstRun: Boolean = false,
    val generatedAt: String? = null,
    val groups: List<ListGroup> = emptyList(),
    val apps: List<AppBlockItem> = emptyList(),
    /** Observe-only lists (decision 0027): they block nothing and only warn the shield about ads. */
    val observe: List<ListItem> = emptyList(),
    val refreshing: Boolean = false,
)

/** Category of the ad-network lists. Hidden entirely when ad lists are not allowed (decision 0007). */
const val CATEGORY_ADS = "ads"

/** Category of the per-app block lists. Shown as a separate section. */
const val CATEGORY_APPS = "apps"

class ListsViewModel(
    private val store: SettingsStore,
    private val catalog: ListCatalog,
    private val distribution: Distribution,
    private val adListsAllowed: Boolean,
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)
    private val loaded = MutableStateFlow(false)
    private val refreshing = MutableStateFlow(false)

    val state: StateFlow<ListsUiState> =
        combine(store.settings, manifest, loaded, refreshing) { settings, m, isLoaded, isRefreshing ->
            buildState(settings, m, isLoaded, isRefreshing)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ListsUiState())

    init {
        reload()
    }

    fun toggleList(
        id: String,
        enabled: Boolean,
    ) {
        viewModelScope.launch { store.update { it.copy(listOverrides = it.listOverrides + (id to enabled)) } }
    }

    fun toggleApp(
        id: String,
        enabled: Boolean,
    ) {
        viewModelScope.launch { store.update { it.copy(blockedApps = if (enabled) it.blockedApps + id else it.blockedApps - id) } }
    }

    fun updateNow() {
        viewModelScope.launch {
            refreshing.value = true
            catalog.refresh()
            manifest.value = catalog.manifest()
            refreshing.value = false
        }
    }

    private fun reload() {
        viewModelScope.launch {
            manifest.value = catalog.manifest()
            loaded.value = true
        }
    }

    private fun visible(m: Manifest): List<ManifestList> =
        m
            .listsFor(distribution)
            .filter { it.kind == ListKind.BLOCK }
            .filter { adListsAllowed || it.category != CATEGORY_ADS }

    private fun buildState(
        settings: FilterSettings?,
        m: Manifest?,
        isLoaded: Boolean,
        isRefreshing: Boolean,
    ): ListsUiState {
        if (m == null) return ListsUiState(loaded = isLoaded, firstRun = isLoaded, refreshing = isRefreshing)
        val lists = visible(m)
        val observeLists = m.listsFor(distribution).filter { it.kind == ListKind.OBSERVE }

        fun enabled(list: ManifestList) = settings?.listOverrides?.get(list.id) ?: list.isDefaultOn(distribution)
        val groups =
            lists
                .filter { it.category != CATEGORY_APPS }
                .groupBy { it.category }
                .map { (category, items) ->
                    ListGroup(category, items.map { ListItem(it.id, enabled(it), it.count, it.license, it.attribution) })
                }
        val apps = lists.filter { it.category == CATEGORY_APPS }.map { AppBlockItem(it.id, settings?.blockedApps?.contains(it.id) == true) }
        val observe = observeLists.map { ListItem(it.id, enabled(it), it.count, it.license, it.attribution) }
        return ListsUiState(true, false, m.generatedAt, groups, apps, observe, isRefreshing)
    }
}

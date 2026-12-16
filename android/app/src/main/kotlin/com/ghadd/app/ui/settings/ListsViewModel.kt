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

/** One category row (item 10): on when any of its lists is on. Several lists are its options. */
data class ListGroup(
    val category: String,
    val items: List<ListItem>,
) {
    val enabled: Boolean get() = items.any { it.enabled }

    /** True when the category has a stronger option, such as the full gambling list. */
    val hasOptions: Boolean get() = items.size > 1

    /** The list that is on, for the option line. Null when the category is off. */
    val selected: ListItem? get() = items.firstOrNull { it.enabled }
}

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
    val refreshFailed: Boolean = false,
)

/** Category of the ad-network lists. Hidden entirely when ad lists are not allowed (decision 0007). */
const val CATEGORY_ADS = "ads"

/** Category of the per-app block lists. Shown as a separate section. */
const val CATEGORY_APPS = "apps"

/** The order of "Block single apps", as in the design. Apps not named here follow. */
private val APP_ORDER = listOf("app-facebook", "app-instagram", "app-tiktok", "app-snapchat", "app-x", "app-reddit", "app-music")

class ListsViewModel(
    private val store: SettingsStore,
    private val catalog: ListCatalog,
    private val distribution: Distribution,
    private val adListsAllowed: Boolean,
) : ViewModel() {
    private val manifest = MutableStateFlow<Manifest?>(null)
    private val loaded = MutableStateFlow(false)
    private val refreshing = MutableStateFlow(false)
    private val failed = MutableStateFlow(false)

    val state: StateFlow<ListsUiState> =
        combine(store.settings, manifest, loaded, refreshing, failed) { settings, m, isLoaded, isRefreshing, isFailed ->
            buildState(settings, m, isLoaded, isRefreshing).copy(refreshFailed = isFailed)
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

    /**
     * The switch of a category row. On turns on the lists that are on by default in this build, or
     * the first one; the stronger option stays off. Off turns every list of the category off.
     */
    fun toggleCategory(
        category: String,
        enabled: Boolean,
    ) {
        val m = manifest.value ?: return
        val lists = visible(m).filter { it.category == category }
        if (lists.isEmpty()) return
        val on =
            if (enabled) {
                lists
                    .filter { it.isDefaultOn(distribution) }
                    .ifEmpty { listOf(lists.first()) }
                    .map { it.id }
                    .toSet()
            } else {
                emptySet()
            }
        viewModelScope.launch { store.update { it.copy(listOverrides = it.listOverrides + lists.associate { l -> l.id to (l.id in on) }) } }
    }

    /** Picks one list of a category, such as the full gambling list, and turns its other lists off. */
    fun chooseOption(
        category: String,
        listId: String,
    ) {
        val m = manifest.value ?: return
        val lists = visible(m).filter { it.category == category }
        if (lists.none { it.id == listId }) return
        viewModelScope.launch {
            store.update {
                it.copy(
                    listOverrides =
                        it.listOverrides +
                            lists.associate { l ->
                                l.id to (l.id == listId)
                            },
                )
            }
        }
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
            failed.value = false
            failed.value = catalog.refresh().isFailure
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
                // Ads come last, next to the ad warnings, as in the design.
                .sortedBy { it.category == CATEGORY_ADS }
        val apps =
            lists
                .filter { it.category == CATEGORY_APPS }
                .sortedBy { APP_ORDER.indexOf(it.id).let { i -> if (i < 0) APP_ORDER.size else i } }
                .map { AppBlockItem(it.id, settings?.blockedApps?.contains(it.id) == true) }
        val observe = observeLists.map { ListItem(it.id, enabled(it), it.count, it.license, it.attribution) }
        return ListsUiState(true, false, m.generatedAt, groups, apps, observe, isRefreshing)
    }
}

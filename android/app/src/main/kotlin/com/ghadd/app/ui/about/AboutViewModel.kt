package com.ghadd.app.ui.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ListCatalog
import com.ghadd.core.blocklist.ListKind
import com.ghadd.core.model.Distribution
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** One source to credit: a distinct attribution with its license. */
data class Attribution(
    val text: String,
    val license: String,
)

data class AboutUiState(
    val loaded: Boolean = false,
    val attributions: List<Attribution> = emptyList(),
)

class AboutViewModel(
    private val catalog: ListCatalog,
    private val distribution: Distribution,
    private val adListsAllowed: Boolean,
) : ViewModel() {
    private val flow = MutableStateFlow(AboutUiState())
    val state: StateFlow<AboutUiState> = flow.asStateFlow()

    init {
        viewModelScope.launch {
            val lists =
                catalog
                    .manifest()
                    ?.listsFor(distribution)
                    .orEmpty()
                    .filter { adListsAllowed || it.category != "ads" }
            flow.value =
                AboutUiState(
                    loaded = true,
                    attributions =
                        lists
                            .filter { it.kind == ListKind.BLOCK || it.kind == ListKind.ALLOW || it.kind == ListKind.OBSERVE }
                            .map { Attribution(it.attribution, it.license) }
                            .distinct(),
                )
        }
    }
}

package com.ghadd.app.ui.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.LicenseTexts
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.ModelCredit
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
    /** Bundled models, read from `models.json` (item 12). */
    val models: List<ModelCredit> = emptyList(),
)

class AboutViewModel(
    private val catalog: ListCatalog,
    private val distribution: Distribution,
    private val adListsAllowed: Boolean,
    private val texts: LicenseTexts? = null,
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
                    models = texts?.modelCredits().orEmpty(),
                    attributions =
                        lists
                            .filter { it.kind == ListKind.BLOCK || it.kind == ListKind.ALLOW || it.kind == ListKind.OBSERVE }
                            .map { Attribution(it.attribution, it.license) }
                            .distinct(),
                )
        }
    }
}

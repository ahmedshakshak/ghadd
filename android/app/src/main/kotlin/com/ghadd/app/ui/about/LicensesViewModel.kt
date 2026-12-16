package com.ghadd.app.ui.about

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.LibraryGroup
import com.ghadd.app.data.LicenseDoc
import com.ghadd.app.data.LicenseTexts
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LicensesUiState(
    val loaded: Boolean = false,
    val libraries: List<LibraryGroup> = emptyList(),
    /** Full texts this build carries. */
    val docs: List<LicenseDoc> = emptyList(),
    /** The text on screen, or null for the list. */
    val open: LicenseDoc? = null,
    val openLines: List<String> = emptyList(),
)

/** Libraries and full license texts (decision 0040). */
class LicensesViewModel(
    private val texts: LicenseTexts,
) : ViewModel() {
    private val flow = MutableStateFlow(LicensesUiState())
    val state: StateFlow<LicensesUiState> = flow.asStateFlow()
    private var reading: Job? = null

    init {
        viewModelScope.launch {
            val docs = LicenseDoc.entries.filter { texts.has(it) }
            flow.update { it.copy(loaded = true, libraries = texts.libraries(), docs = docs) }
        }
    }

    fun open(doc: LicenseDoc) {
        reading?.cancel()
        flow.update { it.copy(open = doc, openLines = emptyList()) }
        reading =
            viewModelScope.launch {
                val lines = texts.read(doc)?.lines().orEmpty()
                flow.update { if (it.open == doc) it.copy(openLines = lines) else it }
            }
    }

    fun close() {
        reading?.cancel()
        flow.update { it.copy(open = null, openLines = emptyList()) }
    }
}

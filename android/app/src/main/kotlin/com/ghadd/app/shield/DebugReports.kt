package com.ghadd.app.shield

import com.ghadd.core.model.FilterSettings
import com.ghadd.feature.shield.report.DebugReport
import com.ghadd.feature.shield.report.DebugReportStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * "Help improve detection: keep the last minute for reports" (decision 0046), for the app's screens
 * and notifications. The shield writes into [store]; this class turns it on and off from the
 * settings and runs the file work off the main thread.
 */
class DebugReports(
    val store: DebugReportStore,
    private val settings: Flow<FilterSettings?>,
    /** `BuildConfig.TEST_BUILD`: the default before the user chooses. */
    val testBuild: Boolean,
    /** Added to every `report.json`: app version, build, phone model, Android version. */
    private val meta: Map<String, String>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** The shield's state for `report.json`, from the current settings. Read at each freeze. */
    private val shieldState: (FilterSettings?) -> JsonObject? = { null },
) {
    val enabled: StateFlow<Boolean> get() = store.enabled
    val reports: StateFlow<List<DebugReport>> get() = store.reports

    /** Follows the setting. Turning it off wipes the buffer and every report at once. */
    fun start(scope: CoroutineScope) {
        settings
            .map { it?.keepsReports(testBuild) ?: testBuild }
            .distinctUntilChanged()
            .onEach { on -> withContext(io) { store.setEnabled(on) } }
            .launchIn(scope)
    }

    /** Freezes the last minute into a report. Null while the setting is off. */
    suspend fun reportMiss(note: String? = null): DebugReport? =
        withContext(io) { store.freeze(note, meta, shieldState(settings.first())) }

    /** True while a report made now would hold at least one capture. */
    suspend fun hasRecentCaptures(): Boolean = withContext(io) { store.hasRecentCaptures() }

    suspend fun setNote(
        id: String,
        note: String,
    ) = withContext(io) { store.setNote(id, note) }

    suspend fun delete(id: String) = withContext(io) { store.delete(id) }

    /** The report as a zip in the shared cache folder, for the share sheet. */
    suspend fun zip(id: String): File? = withContext(io) { store.zip(id) }

    /** Deletes reports older than 24 hours. */
    suspend fun prune() = withContext(io) { store.prune() }
}

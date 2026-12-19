package com.ghadd.app.data

import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.flow.Flow

/** What the app needs from the settings storage. [SettingsRepository] in production, a fake in tests. */
interface SettingsStore {
    /** Current settings, or null before onboarding. */
    val settings: Flow<FilterSettings?>

    suspend fun set(settings: FilterSettings)

    /** Applies [transform]. Does nothing before onboarding. */
    suspend fun update(transform: (FilterSettings) -> FilterSettings)
}

/**
 * Ghadd came to the front (decision 0058): a pause button the user dragged to the X shows again.
 * The switch stays as it is: off stays off.
 */
suspend fun SettingsStore.showPauseButtonAgain() = update { it.withPauseButtonBack() }

class RepositorySettingsStore(
    private val repository: SettingsRepository,
) : SettingsStore {
    override val settings: Flow<FilterSettings?> = repository.settings

    override suspend fun set(settings: FilterSettings) = repository.set(settings)

    override suspend fun update(transform: (FilterSettings) -> FilterSettings) = repository.update(transform)
}

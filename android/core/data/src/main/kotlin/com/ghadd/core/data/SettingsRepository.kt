package com.ghadd.core.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.ghadd.core.model.FilterSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** DataStore payload. [settings] is null until onboarding picks a gender target. */
@Serializable
internal data class StoredSettings(
    val settings: FilterSettings? = null,
)

internal object StoredSettingsSerializer : Serializer<StoredSettings> {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            // An unknown value, for example after a downgrade, falls back to that field's default
            // instead of wiping every setting (review 2026-12-16). A field without one still fails.
            coerceInputValues = true
        }

    override val defaultValue = StoredSettings()

    override suspend fun readFrom(input: InputStream): StoredSettings =
        try {
            json.decodeFromString(StoredSettings.serializer(), input.readBytes().decodeToString())
        } catch (e: SerializationException) {
            throw CorruptionException("Cannot read settings", e)
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("Cannot read settings", e)
        }

    override suspend fun writeTo(
        t: StoredSettings,
        output: OutputStream,
    ) {
        output.write(json.encodeToString(StoredSettings.serializer(), t).encodeToByteArray())
    }
}

/** Persists [FilterSettings]. Corrupt data reads as "no settings" instead of crashing. */
class SettingsRepository internal constructor(
    private val store: DataStore<StoredSettings>,
) {
    /** Current settings, or null before onboarding. */
    val settings: Flow<FilterSettings?> = store.data.map { it.settings?.withEffectiveSensitivity() }

    /** Stores [settings], replacing any earlier value. */
    suspend fun set(settings: FilterSettings) {
        store.updateData { StoredSettings(settings) }
    }

    /** Applies [transform] to the stored settings. Does nothing before onboarding. */
    suspend fun update(transform: (FilterSettings) -> FilterSettings) {
        store.updateData { stored -> stored.settings?.let { StoredSettings(transform(it)) } ?: stored }
    }

    companion object {
        /** Creates a repository backed by [file]. [scope] runs the DataStore writes. */
        fun create(
            file: File,
            scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
        ): SettingsRepository =
            SettingsRepository(
                DataStoreFactory.create(
                    serializer = StoredSettingsSerializer,
                    corruptionHandler = ReplaceFileCorruptionHandler { StoredSettings() },
                    scope = scope,
                    produceFile = { file },
                ),
            )

        fun create(context: Context): SettingsRepository = create(File(context.filesDir, "datastore/filter_settings.json"))
    }
}

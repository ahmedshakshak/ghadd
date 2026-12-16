package com.ghadd.feature.vpn

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What the user last asked of the filter. It is kept on disk, so it outlives the process
 * (decision 0038). It holds no site names: only on or off, the end of a pause and two flags.
 */
data class FilterIntent(
    /** The user turned the filter on. Only Stop, a revoke or another VPN clear it. */
    val wanted: Boolean = false,
    /** Wall-clock end of the user's pause, [UNTIL_RESUMED] for a pause until the user resumes, or null. */
    val pausedUntil: Long? = null,
    /** Android ran the filter as its always-on VPN the last time the filter ran. */
    val alwaysOn: Boolean = false,
    /** The "Filter stopped" notice went out for the current stop. Cleared when the filter runs again. */
    val told: Boolean = false,
) {
    companion object {
        /** [pausedUntil] of a pause with no end: it lasts until the user turns the filter back on (decision 0045). */
        const val UNTIL_RESUMED = Long.MAX_VALUE
    }
}

/** Reads and writes the [FilterIntent]. Writes reach the disk before they return. */
interface FilterIntentStore {
    val state: StateFlow<FilterIntent>

    fun update(transform: (FilterIntent) -> FilterIntent)
}

class InMemoryFilterIntentStore(
    initial: FilterIntent = FilterIntent(),
) : FilterIntentStore {
    private val flow = MutableStateFlow(initial)
    override val state: StateFlow<FilterIntent> = flow.asStateFlow()

    override fun update(transform: (FilterIntent) -> FilterIntent) {
        synchronized(this) { flow.value = transform(flow.value) }
    }
}

/** App-private preferences. Backup is off for the app, so the intent never leaves the phone. */
internal class SharedPreferencesFilterIntentStore(
    context: Context,
) : FilterIntentStore {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(read())
    override val state: StateFlow<FilterIntent> = flow.asStateFlow()

    override fun update(transform: (FilterIntent) -> FilterIntent) {
        synchronized(this) {
            val next = transform(flow.value)
            if (next == flow.value) return
            // commit, not apply: a kill right after Start must not lose the intent.
            prefs.edit(commit = true) {
                putBoolean(WANTED, next.wanted)
                if (next.pausedUntil == null) remove(PAUSED_UNTIL) else putLong(PAUSED_UNTIL, next.pausedUntil)
                putBoolean(ALWAYS_ON, next.alwaysOn)
                putBoolean(TOLD, next.told)
            }
            flow.value = next
        }
    }

    private fun read() =
        FilterIntent(
            wanted = prefs.getBoolean(WANTED, false),
            pausedUntil = if (prefs.contains(PAUSED_UNTIL)) prefs.getLong(PAUSED_UNTIL, 0L) else null,
            alwaysOn = prefs.getBoolean(ALWAYS_ON, false),
            told = prefs.getBoolean(TOLD, false),
        )

    private companion object {
        const val PREFS = "ghadd_filter_intent"
        const val WANTED = "wanted"
        const val PAUSED_UNTIL = "paused_until"
        const val ALWAYS_ON = "always_on"
        const val TOLD = "told"
    }
}

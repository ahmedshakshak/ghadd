package com.ghadd.app.shield

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * "This was wrong" counts per app (decision 0036). Stored on the phone only: no picture, no
 * screen text, nothing sent (decision 0006). The Diagnostics screen shows them.
 */
interface WrongCoverLog {
    /** Package name to the number of wrong covers the user reported in it. */
    val counts: StateFlow<Map<String, Int>>

    fun record(packageName: String)

    fun clear()
}

/** For previews and tests. */
class InMemoryWrongCoverLog(
    initial: Map<String, Int> = emptyMap(),
) : WrongCoverLog {
    private val flow = MutableStateFlow(initial)
    override val counts: StateFlow<Map<String, Int>> = flow.asStateFlow()

    override fun record(packageName: String) {
        flow.update { it + (packageName to (it[packageName] ?: 0) + 1) }
    }

    override fun clear() {
        flow.value = emptyMap()
    }
}

/** App-private preferences. Not backed up: the app turns backup off. */
class SharedPreferencesWrongCoverLog(
    context: Context,
) : WrongCoverLog {
    private val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val flow = MutableStateFlow(read())
    override val counts: StateFlow<Map<String, Int>> = flow.asStateFlow()

    override fun record(packageName: String) {
        val next = (flow.value[packageName] ?: 0) + 1
        prefs.edit { putInt(packageName, next) }
        flow.update { it + (packageName to next) }
    }

    override fun clear() {
        prefs.edit { clear() }
        flow.value = emptyMap()
    }

    private fun read(): Map<String, Int> = prefs.all.mapNotNull { (key, value) -> (value as? Int)?.let { key to it } }.toMap()

    private companion object {
        const val FILE = "ghadd_wrong_covers"
    }
}

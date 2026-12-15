package com.ghadd.feature.vpn

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilterIntentStoreTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun `the intent outlives the process`() {
        val intent = FilterIntent(wanted = true, pausedUntil = 1_700_000_000_000L, alwaysOn = true, told = true)
        SharedPreferencesFilterIntentStore(context).update { intent }
        assertEquals(intent, SharedPreferencesFilterIntentStore(context).state.value)
    }

    @Test
    fun `stop clears everything`() {
        val store = SharedPreferencesFilterIntentStore(context)
        store.update { FilterIntent(wanted = true, pausedUntil = 5L) }
        store.update { FilterIntent() }
        assertEquals(FilterIntent(), SharedPreferencesFilterIntentStore(context).state.value)
    }
}

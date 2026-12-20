package com.ghadd.feature.shield

import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ShieldHostTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `cover protected screens follows the stored setting`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = SettingsRepository.create(tmp.root.resolve("s.json"), backgroundScope)
            val host =
                object : ShieldHost {
                    override val settingsRepository = repo
                }
            assertFalse(host.coverProtectedScreens.first())
            repo.set(FilterSettings(GenderTarget.WOMEN))
            assertFalse(host.coverProtectedScreens.first())
            repo.update { it.copy(coverProtectedScreens = true) }
            assertTrue(host.coverProtectedScreens.first())
            // Decision 0058: a host that names no Appearance choice follows the phone.
            assertNull(host.darkAppearance.first())
        }
}

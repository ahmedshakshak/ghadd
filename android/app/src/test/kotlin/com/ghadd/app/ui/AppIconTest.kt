package com.ghadd.app.ui

import android.app.Application
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.common.APP_ICON_IMAGE_TAG
import com.ghadd.app.ui.common.APP_ICON_LETTER_TAG
import com.ghadd.app.ui.common.AppIcon
import com.ghadd.app.ui.common.AppIcons
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** App tiles show the app's own icon from PackageManager, with the letter tile as the fallback (decisions 0026, 0045). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AppIconTest {
    @get:Rule val compose = createComposeRule()

    private val packageManager = ApplicationProvider.getApplicationContext<Application>().packageManager

    private fun giveIcon(packageName: String) = shadowOf(packageManager).setApplicationIcon(packageName, ColorDrawable(0xFF25D366.toInt()))

    private fun waitForTag(tag: String) =
        compose.waitUntil(TIMEOUT) { compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun `the cache returns the same bitmap for repeat calls`() {
        giveIcon("com.example.icon.repeat")
        val first = AppIcons.load(packageManager, "com.example.icon.repeat", 64)
        assertNotNull(first)
        assertSame(first, AppIcons.load(packageManager, "com.example.icon.repeat", 64))
        assertSame(first, AppIcons.cached("com.example.icon.repeat"))
    }

    @Test
    fun `an app that is gone or hidden has no icon`() {
        assertNull(AppIcons.load(packageManager, "com.example.icon.gone", 64))
        assertNull(AppIcons.cached("com.example.icon.gone"))
    }

    @Test
    fun `the letter tile shows when no icon is available`() {
        compose.setContent { AppIcon(AppEntry("com.example.icon.missing", "Missing")) }
        waitForTag(APP_ICON_LETTER_TAG)
        compose.onAllNodesWithTag(APP_ICON_IMAGE_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the app's own icon shows when the phone has one`() {
        giveIcon("com.example.icon.whatsapp")
        compose.setContent { AppIcon(AppEntry("com.example.icon.whatsapp", "WhatsApp")) }
        waitForTag(APP_ICON_IMAGE_TAG)
        compose.onAllNodesWithTag(APP_ICON_LETTER_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    private companion object {
        const val TIMEOUT = 5_000L
    }
}

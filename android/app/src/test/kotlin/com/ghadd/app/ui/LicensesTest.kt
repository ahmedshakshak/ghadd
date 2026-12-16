package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.LibraryGroup
import com.ghadd.app.data.LicenseDoc
import com.ghadd.app.data.LicenseTexts
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.ui.about.AboutScreen
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.about.LICENSE_TEXT_TAG
import com.ghadd.app.ui.about.LicensesScreen
import com.ghadd.app.ui.about.LicensesViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.Distribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Model credits and library notices on About (decision 0040). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class LicensesTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private class FakeTexts(
        private val docs: Map<LicenseDoc, String>,
        private val tsv: String,
    ) : LicenseTexts {
        override suspend fun read(doc: LicenseDoc) = docs[doc]

        override suspend fun has(doc: LicenseDoc) = doc in docs

        override suspend fun libraries() = LicenseTexts.parseLibraries(tsv)
    }

    private val tsv =
        """
        androidx.compose.ui:ui:1.11.0	Apache-2.0
        androidx.compose.ui:ui-text:1.11.0	Apache-2.0
        com.google.ai.edge.litert:litert:2.4.2	Apache-2.0
        com.squareup.okhttp3:okhttp:5.5.1	Apache-2.0
        """.trimIndent()

    private fun text(value: String) = compose.onNodeWithText(value, substring = true)

    @Test
    fun `parses the generated list into groups`() {
        val groups = LicenseTexts.parseLibraries(tsv + "\nnot a line\n\nbad:module\tMIT\n")
        assertEquals(
            listOf(
                LibraryGroup("androidx.compose.ui", listOf("ui 1.11.0", "ui-text 1.11.0"), "Apache-2.0"),
                LibraryGroup("com.google.ai.edge.litert", listOf("litert 2.4.2"), "Apache-2.0"),
                LibraryGroup("com.squareup.okhttp3", listOf("okhttp 5.5.1"), "Apache-2.0"),
            ),
            groups,
        )
    }

    @Test
    fun `about credits the models and opens the licenses`() {
        var opened = false
        val vm = AboutViewModel(FakeListCatalog(SampleData.manifest()), Distribution.APK, adListsAllowed = true)
        compose.setContent { GhaddTheme(dynamicColor = false) { AboutScreen(vm, {}, onOpenLicenses = { opened = true }) } }
        text("YOLO11n by Ultralytics. License: AGPL-3.0.").assertIsDisplayed()
        text("TinyCLIP ViT-8M/16 image encoder by Microsoft. License: MIT.").assertIsDisplayed()
        text("Open Images V7 by Google LLC").assertIsDisplayed()
        compose.onNodeWithText("Open-source licenses").performScrollTo().performClick()
        assertTrue(opened)
    }

    @Test
    fun `licenses list the libraries and show a full text`() {
        val texts =
            FakeTexts(
                mapOf(
                    LicenseDoc.MODEL_NOTICE to "Ghadd detection models\ngender.tflite: tinyclip-vit-8m-16\n  License: MIT.",
                    LicenseDoc.APACHE_2 to "Apache License\nVersion 2.0, January 2004",
                ),
                tsv,
            )
        val vm = LicensesViewModel(texts)
        compose.setContent { GhaddTheme(dynamicColor = false) { LicensesScreen(vm, onBack = {}) } }
        text("androidx.compose.ui").assertIsDisplayed()
        text("ui 1.11.0, ui-text 1.11.0. License: Apache-2.0").assertIsDisplayed()
        text("com.squareup.okhttp3").assertIsDisplayed()
        compose.onNodeWithText("LiteRT third-party notices").assertDoesNotExist()
        compose.onNodeWithText("Detection models notice").performClick()
        compose.onNodeWithTag(LICENSE_TEXT_TAG).assertIsDisplayed()
        text("License: MIT.").assertIsDisplayed()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Apache License 2.0").performClick()
        text("Version 2.0, January 2004").assertIsDisplayed()
    }

    @Test
    fun `a build without models says it has no model notice`() {
        val vm = LicensesViewModel(FakeTexts(mapOf(LicenseDoc.APACHE_2 to "Apache License"), tsv))
        compose.setContent { GhaddTheme(dynamicColor = false) { LicensesScreen(vm, onBack = {}) } }
        text("This build has no detection models").assertIsDisplayed()
        compose.onNodeWithText("Detection models notice").assertDoesNotExist()
    }
}

package com.ghadd.core.data

import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun TestScope.repo(name: String = "s.json") = SettingsRepository.create(tmp.root.resolve(name), backgroundScope)

    @Test
    fun emptyBeforeOnboarding() =
        runTest(UnconfinedTestDispatcher()) {
            assertNull(repo().settings.first())
        }

    @Test
    fun roundTrip() =
        runTest(UnconfinedTestDispatcher()) {
            val saved =
                FilterSettings(
                    genderTarget = GenderTarget.WOMEN,
                    blockedApps = setOf("app-tiktok"),
                    listOverrides = mapOf("hagezi-nsfw" to false),
                    shieldMode = ShieldMode.BLUR,
                )
            val repo = repo()
            repo.set(saved)
            assertEquals(saved, repo.settings.first())
        }

    @Test
    fun oldStoredSensitivityThatWasNeverChosenLoadsAsTheNewDefault() =
        runTest(UnconfinedTestDispatcher()) {
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","hideSensitivity":0.7}}""")
            assertEquals(0.60f, repo("old.json").settings.first()!!.hideSensitivity)
        }

    @Test
    fun aChosenSensitivityStays() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN, hideSensitivity = 0.80f, hideSensitivityChosen = true))
            assertEquals(0.80f, repo.settings.first()!!.hideSensitivity)
        }

    @Test
    fun aNewInstallGetsTheDefault() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN))
            assertEquals(0.60f, repo.settings.first()!!.hideSensitivity)
        }

    @Test
    fun updateChangesStoredValue() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(genderTarget = GenderTarget.WOMEN))
            repo.update { it.copy(hideAllPeople = true) }
            assertEquals(true, repo.settings.first()?.hideAllPeople)
        }

    @Test
    fun updateBeforeOnboardingDoesNothing() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.update { it.copy(hideAllPeople = true) }
            assertNull(repo.settings.first())
        }

    @Test
    fun corruptFileReadsAsNull() =
        runTest(UnconfinedTestDispatcher()) {
            tmp.root.resolve("bad.json").writeText("{ not json ]")
            assertNull(repo("bad.json").settings.first())
        }

    @Test
    fun fileWrittenBeforeCoverProtectedScreensStillLoads() =
        runTest(UnconfinedTestDispatcher()) {
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"MEN","hideAllPeople":false,"shieldMode":"BLUR"}}""")
            val loaded = repo("old.json").settings.first()
            assertEquals(GenderTarget.MEN, loaded?.genderTarget)
            assertEquals(false, loaded?.coverProtectedScreens)
        }

    @Test
    fun fileWrittenBeforeTheAdvancedShieldPartsLoadsWithEveryPartOn() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0047: an older build saved none of these fields.
            tmp.root.resolve("old.json").writeText(
                """{"settings":{"genderTarget":"WOMEN","shieldMode":"SMART_STRICT","closeButtonDelay":"TWENTY"}}""",
            )
            val loaded = repo("old.json").settings.first()!!
            assertEquals(CloseButtonDelay.TWENTY, loaded.closeButtonDelay)
            assertEquals(true, loaded.hidePeople)
            assertEquals(true, loaded.coverAds)
            assertEquals(AdWithNobody.SHOW, loaded.adWithNobody)
            assertEquals(true, loaded.adCloseHole)
            assertEquals(true, loaded.adCornerPeek)
            assertEquals(true, loaded.coverFirstSponsored)
            assertEquals(true, loaded.coverFirstShortVideoStart)
        }

    @Test
    fun fileWrittenBeforeTheCoverLookLoadsWithTheModesLook() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0061: an older build saved no cover look.
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","shieldMode":"BLUR"}}""")
            val loaded = repo("old.json").settings.first()!!
            assertEquals(CoverLook.BLURRED, loaded.coverLookEffective)
            assertEquals(BlurStrength.DEFAULT, loaded.blurStrength)
        }

    @Test
    fun fileWithAFrostedLookLoadsBlurredWithItsStrength() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0061: the frosted build saved FROSTED and its strength.
            tmp.root
                .resolve("frosted.json")
                .writeText("""{"settings":{"genderTarget":"WOMEN","shieldMode":"SMART_STRICT","coverLook":"FROSTED","frostStrength":80}}""")
            val loaded = repo("frosted.json").settings.first()!!
            assertEquals(CoverLook.BLURRED, loaded.coverLookEffective)
            assertEquals(80, loaded.blurStrength)
        }

    @Test
    fun fileWrittenBeforeTheDnsServerChoiceLoadsWithTheDefaultServer() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0048: an older build saved no dnsServer field.
            tmp.root.resolve("old.json").writeText(
                """{"settings":{"genderTarget":"MEN","youTubeRestriction":"STRICT","listOverrides":{"hagezi-pro":true}}}""",
            )
            val loaded = repo("old.json").settings.first()!!
            assertEquals(
                FilterSettings(
                    GenderTarget.MEN,
                    youTubeRestriction = YouTubeRestriction.STRICT,
                    listOverrides = mapOf("hagezi-pro" to true),
                ),
                loaded,
            )
            assertNull(loaded.dnsServer)
        }

    @Test
    fun aChosenDnsServerIsStored() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN))
            repo.update { it.copy(dnsServer = "https://dns.example.com/dns-query") }
            assertEquals("https://dns.example.com/dns-query", repo.settings.first()!!.dnsServer)
        }

    @Test
    fun fileWrittenBeforeTheRecentActivitySwitchLoadsWithRecordingOn() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0033, amended 2026-12-18: an older build saved no recordActivity field.
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","allowedDomains":["ok.example"]}}""")
            val loaded = repo("old.json").settings.first()!!
            assertEquals(true, loaded.recordActivity)
            assertEquals(setOf("ok.example"), loaded.allowedDomains)
        }

    @Test
    fun recentActivitySwitchedOffIsStored() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN))
            repo.update { it.copy(recordActivity = false) }
            assertEquals(false, repo.settings.first()!!.recordActivity)
            assertTrue(
                tmp.root
                    .resolve("s.json")
                    .readText()
                    .contains("\"recordActivity\":false"),
            )
        }

    @Test
    fun fileWrittenBeforeSafetyCheckFirstFollowsTheMode() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0053: an older build saved no safetyCheckFirst field.
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","shieldMode":"BLUR"}}""")
            val loaded = repo("old.json").settings.first()!!
            assertNull(loaded.safetyCheckFirst)
            assertEquals(false, loaded.safetyCheckFirstEffective)
        }

    @Test
    fun aSafetyCheckFirstChoiceIsStoredAndOutlivesAModeChange() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR))
            repo.update { it.copy(safetyCheckFirst = true) }
            repo.update { it.copy(shieldMode = ShieldMode.SMART_STRICT) }
            repo.update { it.copy(shieldMode = ShieldMode.BLUR) }
            assertEquals(true, repo.settings.first()!!.safetyCheckFirst)
            assertTrue(
                tmp.root
                    .resolve("s.json")
                    .readText()
                    .contains("\"safetyCheckFirst\":true"),
            )
        }

    @Test
    fun fileWrittenBeforeLightModeLoadsAutomaticAndFollowsTheMode() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0055: an older build saved no lightMode or coverRest field.
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","shieldMode":"BLUR"}}""")
            val loaded = repo("old.json").settings.first()!!
            assertEquals(LightMode.AUTOMATIC, loaded.lightMode)
            assertNull(loaded.coverRest)
            assertEquals(false, loaded.coverRestEffective)
        }

    @Test
    fun lightModeAndCoverRestChoicesAreStored() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR))
            repo.update { it.copy(lightMode = LightMode.ON, coverRest = true) }
            repo.update { it.copy(shieldMode = ShieldMode.SMART_STRICT) }
            val loaded = repo.settings.first()!!
            assertEquals(LightMode.ON, loaded.lightMode)
            assertEquals(true, loaded.coverRest)
            val text = tmp.root.resolve("s.json").readText()
            assertTrue(text.contains("\"lightMode\":\"ON\""))
            assertTrue(text.contains("\"coverRest\":true"))
        }

    @Test
    fun fileWrittenBeforeThePauseButtonLoadsWithItOn() =
        runTest(UnconfinedTestDispatcher()) {
            // Decision 0058: an older build saved no pauseButton or pauseButtonHidden field.
            tmp.root.resolve("old.json").writeText("""{"settings":{"genderTarget":"WOMEN","shieldMode":"BLUR"}}""")
            val loaded = repo("old.json").settings.first()!!
            assertEquals(true, loaded.pauseButton)
            assertEquals(false, loaded.pauseButtonHidden)
            assertEquals(true, loaded.pauseButtonShown)
        }

    @Test
    fun thePauseButtonSwitchAndTheHiddenFlagAreStored() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = repo()
            repo.set(FilterSettings(GenderTarget.WOMEN))
            // A drop on the X survives a restart of the service or the phone: it is in the file.
            repo.update { it.withPauseButtonOnX() }
            assertEquals(false, repo.settings.first()!!.pauseButtonShown)
            assertTrue(
                tmp.root
                    .resolve("s.json")
                    .readText()
                    .contains("\"pauseButtonHidden\":true"),
            )
            repo.update { it.withPauseButtonBack() }
            assertEquals(true, repo.settings.first()!!.pauseButtonShown)
            repo.update { it.withPauseButton(false) }
            assertEquals(false, repo.settings.first()!!.pauseButtonShown)
            assertTrue(
                tmp.root
                    .resolve("s.json")
                    .readText()
                    .contains("\"pauseButton\":false"),
            )
        }

    @Test
    fun unknownEnumReadsAsNull() =
        runTest(UnconfinedTestDispatcher()) {
            tmp.root.resolve("bad.json").writeText("""{"settings":{"genderTarget":"NOPE"}}""")
            assertNull(repo("bad.json").settings.first())
        }

    @Test
    fun unknownValueOfAFieldWithADefaultKeepsTheRest() =
        runTest(UnconfinedTestDispatcher()) {
            // Review 2026-12-16: after a downgrade, one unknown value wiped every setting.
            tmp.root.resolve("new.json").writeText(
                """{"settings":{"genderTarget":"WOMEN","shieldMode":"FUTURE_MODE","closeButtonDelay":"SIXTY",""" +
                    """"youTubeRestriction":"LOCKED","blockedApps":["app-tiktok"],"allowedDomains":["ok.example"]}}""",
            )
            val loaded = repo("new.json").settings.first()
            assertEquals(
                FilterSettings(genderTarget = GenderTarget.WOMEN, blockedApps = setOf("app-tiktok"), allowedDomains = setOf("ok.example")),
                loaded,
            )
        }
}

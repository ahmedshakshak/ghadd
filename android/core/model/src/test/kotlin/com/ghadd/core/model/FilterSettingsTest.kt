package com.ghadd.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FilterSettingsTest {
    @Test
    fun `defaults follow the decision records`() {
        val settings = FilterSettings(genderTarget = GenderTarget.WOMEN)
        assertEquals(ShieldMode.SMART_STRICT, settings.shieldMode)
        assertEquals(30, settings.closeButtonDelay.seconds)
        assertEquals(YouTubeRestriction.MODERATE, settings.youTubeRestriction)
        assertEquals(false, settings.hideAllPeople)
        assertEquals(false, settings.coverProtectedScreens)
        assertEquals(emptySet<String>(), settings.filterBypassApps)
        assertEquals(emptySet<String>(), settings.allowedDomains)
        assertEquals(true, settings.recordActivity)
        assertEquals(0.60f, settings.hideSensitivity)
        assertEquals(false, settings.hideSensitivityChosen)
        assertEquals(false, settings.showDetections)
        assertEquals(null, settings.dnsServer)
    }

    /** Decision 0047: every part of the shield is on by default, as before the Advanced screen. */
    @Test
    fun `advanced shield parts are all on by default`() {
        val settings = FilterSettings(genderTarget = GenderTarget.WOMEN)
        assertEquals(true, settings.hidePeople)
        assertEquals(true, settings.coverAds)
        assertEquals(AdWithNobody.SHOW, settings.adWithNobody)
        assertEquals(true, settings.adCloseHole)
        assertEquals(true, settings.adCornerPeek)
        assertEquals(true, settings.coverFirstSponsored)
        assertEquals(true, settings.coverFirstShortVideoStart)
    }

    /** Decision 0011 fallback: a build without ad covering reads Hide people on and Cover ads off, nothing else. */
    @Test
    fun `a build without ad covering reads hide people on and cover ads off`() {
        val adsOnly = FilterSettings(genderTarget = GenderTarget.WOMEN, hidePeople = false, adCloseHole = false)
        assertEquals(adsOnly, adsOnly.withAdCoverAllowed(true))
        assertEquals(adsOnly.copy(hidePeople = true, coverAds = false), adsOnly.withAdCoverAllowed(false))
    }

    @Test
    fun `settings stored before the advanced shield parts existed load unchanged`() {
        val old =
            """{"genderTarget":"MEN","shieldMode":"STRICT_EVERYWHERE","closeButtonDelay":"TEN",""" +
                """"shieldAllowlist":["com.example.bank"],"hideSensitivity":0.8,"hideSensitivityChosen":true,"keepReports":true}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(
            FilterSettings(
                genderTarget = GenderTarget.MEN,
                shieldMode = ShieldMode.STRICT_EVERYWHERE,
                closeButtonDelay = CloseButtonDelay.TEN,
                shieldAllowlist = setOf("com.example.bank"),
                hideSensitivity = 0.8f,
                hideSensitivityChosen = true,
                keepReports = true,
            ),
            settings,
        )
        assertEquals(true, settings.hidePeople)
        assertEquals(true, settings.coverAds)
        assertEquals(AdWithNobody.SHOW, settings.adWithNobody)
    }

    /** Decision 0048: settings saved before the DNS server choice use the default servers. */
    @Test
    fun `settings stored before the dns server existed load unchanged with the default server`() {
        val old =
            """{"genderTarget":"WOMEN","youTubeRestriction":"STRICT","blockedApps":["app-x"],""" +
                """"allowedDomains":["ok.example"],"filterBypassApps":["com.example.bank"],"coverAds":false}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(
            FilterSettings(
                genderTarget = GenderTarget.WOMEN,
                youTubeRestriction = YouTubeRestriction.STRICT,
                blockedApps = setOf("app-x"),
                allowedDomains = setOf("ok.example"),
                filterBypassApps = setOf("com.example.bank"),
                coverAds = false,
            ),
            settings,
        )
        assertEquals(null, settings.dnsServer)
    }

    @Test
    fun `settings stored before hideSensitivity existed still load with the default`() {
        // Phone review 2026-12-16, item 4 (decision 0044).
        val old = """{"genderTarget":"WOMEN","shieldMode":"BLUR","blockedApps":["app-x"],"allowedDomains":["ok.example"]}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(FilterSettings.DEFAULT_HIDE_SENSITIVITY, settings.hideSensitivity)
        assertEquals(0.60f, settings.hideThreshold)
        assertEquals(false, settings.showDetections)
    }

    @Test
    fun `an old stored 0_70 that was never chosen loads as the new default`() {
        val old = """{"genderTarget":"WOMEN","hideSensitivity":0.7}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(false, settings.hideSensitivityChosen)
        assertEquals(0.60f, settings.withEffectiveSensitivity().hideSensitivity)
    }

    @Test
    fun `a value the user chose stays, including 0_70`() {
        val chosen80 = FilterSettings(GenderTarget.WOMEN, hideSensitivity = 0.80f, hideSensitivityChosen = true)
        assertEquals(0.80f, chosen80.withEffectiveSensitivity().hideSensitivity)
        val chosen70 = chosen80.copy(hideSensitivity = 0.70f)
        assertEquals(0.70f, chosen70.withEffectiveSensitivity().hideSensitivity)
    }

    @Test
    fun `the hide threshold stays between 0_50 and 0_90`() {
        fun threshold(value: Float) = FilterSettings(GenderTarget.WOMEN, hideSensitivity = value).hideThreshold
        assertEquals(0.50f, threshold(0.50f))
        assertEquals(0.85f, threshold(0.85f))
        assertEquals(0.90f, threshold(0.90f))
        // A stored value out of range, for example from a newer app, is pulled in instead of failing.
        assertEquals(0.50f, threshold(0.2f))
        assertEquals(0.90f, threshold(1.5f))
        assertEquals(FilterSettings.DEFAULT_HIDE_SENSITIVITY, threshold(Float.NaN))
    }

    @Test
    fun `settings stored before coverProtectedScreens existed still load`() {
        val old = """{"genderTarget":"WOMEN","shieldMode":"BLUR","shieldAllowlist":["com.example.bank"]}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(false, settings.coverProtectedScreens)
        assertEquals(ShieldMode.BLUR, settings.shieldMode)
        assertEquals(setOf("com.example.bank"), settings.shieldAllowlist)
    }

    @Test
    fun `settings stored before the filter bypass and allowed domains existed still load`() {
        val old =
            """{"genderTarget":"MEN","shieldAllowlist":[],"blockedApps":["app-x"],""" +
                """"listOverrides":{"hagezi-pro":true},"coverProtectedScreens":true}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(emptySet<String>(), settings.filterBypassApps)
        assertEquals(emptySet<String>(), settings.allowedDomains)
        assertEquals(setOf("app-x"), settings.blockedApps)
        assertEquals(true, settings.coverProtectedScreens)
    }

    @Test
    fun `settings stored before the recent activity switch existed load with recording on`() {
        val old = """{"genderTarget":"WOMEN","allowedDomains":["example.org"]}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(true, settings.recordActivity)
        assertEquals(setOf("example.org"), settings.allowedDomains)
    }

    @Test
    fun `settings survive a JSON round trip`() {
        val settings =
            FilterSettings(
                genderTarget = GenderTarget.BOTH,
                shieldAllowlist = setOf("com.example.bank"),
                blockedApps = setOf("app-tiktok"),
                listOverrides = mapOf("hagezi-pro" to true),
                coverProtectedScreens = true,
                filterBypassApps = setOf("com.example.bank"),
                allowedDomains = setOf("example.org"),
                recordActivity = false,
                hideSensitivity = 0.85f,
                showDetections = true,
                keepReports = false,
                hidePeople = false,
                adWithNobody = AdWithNobody.KEEP_COVERED,
                adCloseHole = false,
                adCornerPeek = false,
                coverFirstSponsored = false,
                coverFirstShortVideoStart = false,
                dnsServer = "https://dns.example.com/dns-query",
                safetyCheckFirst = false,
                lightMode = LightMode.ON,
                coverRest = false,
                pauseButton = false,
                pauseButtonHidden = true,
            )
        val json = Json.encodeToString(FilterSettings.serializer(), settings)
        assertEquals(settings, Json.decodeFromString(FilterSettings.serializer(), json))
    }

    /** Decision 0053: Safety check first follows the mode until the user flips it. */
    @Test
    fun `safety check first follows the mode until the user chooses`() {
        val unset = FilterSettings(GenderTarget.WOMEN)
        assertEquals(null, unset.safetyCheckFirst)
        assertEquals(true, unset.safetyCheckFirstEffective)
        assertEquals(false, unset.copy(shieldMode = ShieldMode.BLUR).safetyCheckFirstEffective)
        assertEquals(true, unset.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE).safetyCheckFirstEffective)
        // A choice stays across a mode change.
        val off = unset.copy(safetyCheckFirst = false)
        for (mode in ShieldMode.entries) assertEquals(false, off.copy(shieldMode = mode).safetyCheckFirstEffective)
        val on = unset.copy(shieldMode = ShieldMode.BLUR, safetyCheckFirst = true)
        for (mode in ShieldMode.entries) assertEquals(true, on.copy(shieldMode = mode).safetyCheckFirstEffective)
        // Settings stored before decision 0053 have no such field.
        val old = Json.decodeFromString(FilterSettings.serializer(), """{"genderTarget":"WOMEN","shieldMode":"BLUR"}""")
        assertEquals(null, old.safetyCheckFirst)
        assertEquals(false, old.safetyCheckFirstEffective)
    }

    /** Decision 0055: Automatic turns light mode on above the 150 ms line; On and Off ignore the time. */
    @Test
    fun `light mode follows the measured gender-model time on automatic`() {
        assertEquals(150L, LightMode.SLOW_GENDER_MODEL_MILLIS)
        assertEquals(LightMode.AUTOMATIC, FilterSettings(GenderTarget.WOMEN).lightMode)
        // A Galaxy M31: one run takes about 1.6 s.
        assertEquals(true, LightMode.AUTOMATIC.isOn(1614L))
        assertEquals(true, LightMode.AUTOMATIC.isOn(151L))
        // At the line or below: normal mode. A Galaxy S942B checks a person in 39 to 75 ms.
        assertEquals(false, LightMode.AUTOMATIC.isOn(150L))
        assertEquals(false, LightMode.AUTOMATIC.isOn(39L))
        // Not measured yet: normal mode.
        assertEquals(false, LightMode.AUTOMATIC.isOn(null))
        for (millis in listOf(null, 0L, 39L, 150L, 1614L)) {
            assertEquals(true, LightMode.ON.isOn(millis))
            assertEquals(false, LightMode.OFF.isOn(millis))
        }
    }

    /** Decision 0055: Cover the rest follows the mode until the user flips it, as Safety check first does. */
    @Test
    fun `cover the rest follows the mode until the user chooses`() {
        val unset = FilterSettings(GenderTarget.WOMEN)
        assertEquals(null, unset.coverRest)
        assertEquals(true, unset.coverRestEffective)
        assertEquals(false, unset.copy(shieldMode = ShieldMode.BLUR).coverRestEffective)
        assertEquals(true, unset.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE).coverRestEffective)
        assertEquals(false, FilterSettings.coverRestDefault(ShieldMode.BLUR))
        assertEquals(true, FilterSettings.coverRestDefault(ShieldMode.SMART_STRICT))
        // A choice stays across a mode change.
        val off = unset.copy(coverRest = false)
        for (mode in ShieldMode.entries) assertEquals(false, off.copy(shieldMode = mode).coverRestEffective)
        val on = unset.copy(shieldMode = ShieldMode.BLUR, coverRest = true)
        for (mode in ShieldMode.entries) assertEquals(true, on.copy(shieldMode = mode).coverRestEffective)
        // Settings stored before decision 0055 have no such fields.
        val old = Json.decodeFromString(FilterSettings.serializer(), """{"genderTarget":"WOMEN","shieldMode":"BLUR"}""")
        assertEquals(LightMode.AUTOMATIC, old.lightMode)
        assertEquals(null, old.coverRest)
        assertEquals(false, old.coverRestEffective)
    }

    /** Decision 0058: the floating pause button is on by default, also for settings saved before it. */
    @Test
    fun `the pause button is on by default and for settings stored before it existed`() {
        val fresh = FilterSettings(GenderTarget.WOMEN)
        assertEquals(true, fresh.pauseButton)
        assertEquals(false, fresh.pauseButtonHidden)
        assertEquals(true, fresh.pauseButtonShown)
        val old = Json.decodeFromString(FilterSettings.serializer(), """{"genderTarget":"WOMEN","shieldMode":"BLUR"}""")
        assertEquals(true, old.pauseButton)
        assertEquals(false, old.pauseButtonHidden)
        assertEquals(true, old.pauseButtonShown)
    }

    /** Decision 0058: the X hides the button until Ghadd is opened. The switch always wins. */
    @Test
    fun `the X hides the pause button until Ghadd opens, and the switch decides`() {
        val on = FilterSettings(GenderTarget.WOMEN)
        // A drop on the X sets the flag. The switch stays on.
        val dropped = on.withPauseButtonOnX()
        assertEquals(true, dropped.pauseButton)
        assertEquals(true, dropped.pauseButtonHidden)
        assertEquals(false, dropped.pauseButtonShown)
        assertSame(dropped, dropped.withPauseButtonOnX())
        // Opening Ghadd clears the flag. With no flag nothing changes.
        assertEquals(on, dropped.withPauseButtonBack())
        assertSame(on, on.withPauseButtonBack())
        // Switch off: never shown, whatever the flag says. Opening Ghadd does not bring it back.
        val off = on.withPauseButton(false)
        assertEquals(false, off.pauseButtonShown)
        assertEquals(false, off.withPauseButtonBack().pauseButtonShown)
        assertEquals(false, off.copy(pauseButtonHidden = true).pauseButtonShown)
        assertEquals(false, off.copy(pauseButtonHidden = true).withPauseButtonBack().pauseButtonShown)
        // Switch on: shown at once, and the flag goes.
        assertEquals(on, dropped.withPauseButton(true))
        assertEquals(on, off.copy(pauseButtonHidden = true).withPauseButton(true))
        // Switch off after a drop on the X, then on again: shown.
        assertEquals(true, dropped.withPauseButton(false).withPauseButton(true).pauseButtonShown)
    }

    /** Every field away from its default. */
    private val custom =
        FilterSettings(
            genderTarget = GenderTarget.MEN,
            hideAllPeople = false,
            shieldMode = ShieldMode.BLUR,
            closeButtonDelay = CloseButtonDelay.TEN,
            youTubeRestriction = YouTubeRestriction.STRICT,
            shieldAllowlist = setOf("com.example.bank"),
            blockedApps = setOf("app-tiktok"),
            listOverrides = mapOf("hagezi-pro" to true),
            coverProtectedScreens = true,
            filterBypassApps = setOf("com.example.car"),
            allowedDomains = setOf("example.org"),
            recordActivity = false,
            hideSensitivity = 0.80f,
            hideSensitivityChosen = true,
            showDetections = true,
            keepReports = true,
            hidePeople = false,
            coverAds = false,
            adWithNobody = AdWithNobody.KEEP_COVERED,
            adCloseHole = false,
            adCornerPeek = false,
            coverFirstSponsored = false,
            coverFirstShortVideoStart = false,
            dnsServer = "https://dns.example.com/dns-query",
            safetyCheckFirst = true,
            lightMode = LightMode.OFF,
            coverRest = true,
            pauseButton = false,
            pauseButtonHidden = true,
            coverLook = CoverLook.FROSTED,
            frostStrength = 90,
        )

    /** Decision 0054: Reset screen shield settings. */
    @Test
    fun `resetting the shield restores its defaults and leaves the site filter alone`() {
        val fresh = FilterSettings(GenderTarget.MEN)
        val kept = custom.resetShield(clearLists = false)
        assertEquals(
            custom.copy(
                shieldMode = fresh.shieldMode,
                closeButtonDelay = fresh.closeButtonDelay,
                coverProtectedScreens = false,
                hideSensitivity = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
                hideSensitivityChosen = false,
                hidePeople = true,
                coverAds = true,
                adWithNobody = AdWithNobody.SHOW,
                adCloseHole = true,
                adCornerPeek = true,
                coverFirstSponsored = true,
                coverFirstShortVideoStart = true,
                safetyCheckFirst = null,
                lightMode = LightMode.AUTOMATIC,
                coverRest = null,
                pauseButton = true,
                pauseButtonHidden = false,
                coverLook = CoverLook.STANDARD,
                frostStrength = FrostStrength.DEFAULT,
            ),
            kept,
        )
        assertEquals(setOf("com.example.bank"), kept.shieldAllowlist)
        assertEquals(emptySet<String>(), custom.resetShield(clearLists = true).shieldAllowlist)
        // Who to hide has no default: first run asks for it.
        val all = custom.copy(genderTarget = GenderTarget.BOTH, hideAllPeople = true).resetShield(clearLists = true)
        assertEquals(GenderTarget.BOTH, all.genderTarget)
        assertEquals(true, all.hideAllPeople)
    }

    /** Decision 0054: Reset site filter settings. */
    @Test
    fun `resetting the site filter restores its defaults and leaves the shield alone`() {
        val kept = custom.resetSiteFilter(clearLists = false)
        assertEquals(
            custom.copy(
                listOverrides = emptyMap(),
                blockedApps = emptySet(),
                youTubeRestriction = YouTubeRestriction.MODERATE,
                dnsServer = null,
                recordActivity = true,
            ),
            kept,
        )
        val cleared = custom.resetSiteFilter(clearLists = true)
        assertEquals(emptySet<String>(), cleared.filterBypassApps)
        assertEquals(emptySet<String>(), cleared.allowedDomains)
        assertEquals(setOf("com.example.bank"), cleared.shieldAllowlist)
    }

    @Test
    fun `both resets with lists leave only who to hide, the developer view and the reports switch`() {
        assertEquals(
            FilterSettings(GenderTarget.MEN, showDetections = true, keepReports = true),
            custom.resetShield(clearLists = true).resetSiteFilter(clearLists = true),
        )
    }

    @Test
    fun `debug reports are off in store builds and on in test builds until the user chooses`() {
        val unset = FilterSettings(GenderTarget.WOMEN)
        assertEquals(null, unset.keepReports)
        assertEquals(false, unset.keepsReports(testBuild = false))
        assertEquals(true, unset.keepsReports(testBuild = true))
        assertEquals(false, unset.copy(keepReports = false).keepsReports(testBuild = true))
        assertEquals(true, unset.copy(keepReports = true).keepsReports(testBuild = false))
        // Settings stored before decision 0046 have no such field.
        val old = Json { ignoreUnknownKeys = true }.decodeFromString(FilterSettings.serializer(), """{"genderTarget":"WOMEN"}""")
        assertEquals(null, old.keepReports)
    }

    @Test
    fun `distribution ids match lists yaml`() {
        assertEquals(Distribution.PLAY, Distribution.fromId("play"))
        assertEquals(Distribution.APK, Distribution.fromId("apk"))
        assertThrows<IllegalArgumentException> { Distribution.fromId("web") }
    }
}

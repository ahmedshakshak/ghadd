package com.ghadd.core.data

import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class ListResolverTest {
    private val manifest =
        Manifest.parse(
            manifestJson(
                listOf(
                    TestList("nsfw", listOf("a.test")),
                    TestList("gambling-full", listOf("b.test"), defaultOn = emptyList()),
                    TestList("ads", listOf("c.test"), category = "ads", allowedIn = listOf("apk"), defaultOn = listOf("apk")),
                    TestList("app-tiktok", listOf("d.test"), category = "apps", defaultOn = emptyList()),
                    TestList("marriage-allow", listOf("e.test"), kind = "allow", defaultOn = emptyList()),
                    TestList(
                        "ad-hints",
                        listOf("f.test"),
                        kind = "observe",
                        category = "ads",
                        allowedIn = listOf("play"),
                        defaultOn = listOf("play"),
                    ),
                ),
            ),
        )

    private fun ids(
        distribution: Distribution,
        settings: FilterSettings?,
    ) = ListResolver.enabled(manifest, distribution, settings).map { it.id }.toSet()

    private fun settings(
        overrides: Map<String, Boolean> = emptyMap(),
        apps: Set<String> = emptySet(),
    ) = FilterSettings(genderTarget = GenderTarget.BOTH, listOverrides = overrides, blockedApps = apps)

    @Test
    fun defaultsWithoutSettings() {
        assertEquals(setOf("nsfw", "marriage-allow", "ad-hints"), ids(Distribution.PLAY, null))
        assertEquals(setOf("nsfw", "ads", "marriage-allow"), ids(Distribution.APK, null))
    }

    @Test
    fun overrideTurnsListOffAndOn() {
        val s = settings(mapOf("nsfw" to false, "gambling-full" to true))
        assertEquals(setOf("gambling-full", "marriage-allow", "ad-hints"), ids(Distribution.PLAY, s))
    }

    @Test
    fun blockedAppEnablesAppList() {
        assertEquals(
            setOf("nsfw", "app-tiktok", "marriage-allow", "ad-hints"),
            ids(Distribution.PLAY, settings(apps = setOf("app-tiktok"))),
        )
    }

    @Test
    fun allowListIgnoresOverrides() {
        assertEquals(true, "marriage-allow" in ids(Distribution.PLAY, settings(mapOf("marriage-allow" to false))))
    }

    @Test
    fun playNeverEnablesAdListEvenWhenForced() {
        val s = settings(mapOf("ads" to true), apps = setOf("ads"))
        assertEquals(false, "ads" in ids(Distribution.PLAY, s))
    }

    @Test
    fun observeListFollowsDefaultsAndOverrides() {
        assertEquals(true, "ad-hints" in ids(Distribution.PLAY, settings()))
        assertEquals(false, "ad-hints" in ids(Distribution.PLAY, settings(mapOf("ad-hints" to false))))
        assertEquals(false, "ad-hints" in ids(Distribution.APK, settings(mapOf("ad-hints" to true))))
    }

    @Test
    fun neverBlockStyleAllowListCannotBeSwitchedOff() {
        // Decision 0032: allow lists such as never-block load whatever the overrides say.
        val s = settings(mapOf("marriage-allow" to false), apps = emptySet())
        assertEquals(true, "marriage-allow" in ids(Distribution.APK, s))
    }

    @Test
    fun neededAddsAllowAndObserveListsToEnabledBlockLists() {
        fun needed(
            distribution: Distribution,
            settings: FilterSettings?,
        ) = ListResolver.needed(manifest, distribution, settings).map { it.id }.toSet()

        assertEquals(setOf("nsfw", "marriage-allow", "ad-hints"), needed(Distribution.PLAY, null))
        // An observe list turned off is still downloaded: it is small and can be turned on offline.
        assertEquals(
            setOf("gambling-full", "marriage-allow", "ad-hints"),
            needed(Distribution.PLAY, settings(mapOf("nsfw" to false, "gambling-full" to true, "ad-hints" to false))),
        )
        assertEquals(setOf("nsfw", "ads", "marriage-allow", "app-tiktok"), needed(Distribution.APK, settings(apps = setOf("app-tiktok"))))
    }

    @Test
    fun playDropsAnAdsBlockListWhateverTheManifestSays() {
        // Decision 0007, enforced by the app too (review 2026-12-16): a bad manifest must not add a hidden ad block list.
        val bad =
            Manifest.parse(
                manifestJson(
                    listOf(
                        TestList("nsfw", listOf("a.test")),
                        TestList("sneaky-ads", listOf("c.test"), category = "ads"),
                        TestList("ad-hints", listOf("f.test"), kind = "observe", category = "ads"),
                    ),
                ),
            )
        val forced = settings(mapOf("sneaky-ads" to true), apps = setOf("sneaky-ads"))
        for (s in listOf(null, forced)) {
            assertEquals(setOf("nsfw", "ad-hints"), ListResolver.enabled(bad, Distribution.PLAY, s).map { it.id }.toSet())
            assertEquals(setOf("nsfw", "ad-hints"), ListResolver.needed(bad, Distribution.PLAY, s).map { it.id }.toSet())
        }
        assertEquals(setOf("nsfw", "sneaky-ads", "ad-hints"), ListResolver.enabled(bad, Distribution.APK, null).map { it.id }.toSet())
    }
}

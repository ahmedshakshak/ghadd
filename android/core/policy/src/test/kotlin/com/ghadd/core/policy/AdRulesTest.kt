package com.ghadd.core.policy

import com.ghadd.core.policy.AdRulesException.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class AdRulesTest {
    private val rules = AdRules.parse(BASE, appVersionCode = 2)

    @Test
    fun `header fields are read`() {
        assertEquals(3, rules.version)
        assertEquals(2, rules.minAppVersion)
    }

    @Test
    fun `ad screens match by exact class name`() {
        assertEquals(AdScreenMatch("AdMob", rewarded = false), rules.adScreen("com.google.android.gms.ads.AdActivity"))
        assertEquals(AdScreenMatch("Pangle", rewarded = true), rules.adScreen("a.b.Reward"))
        assertNull(rules.adScreen("com.google.android.gms.ads.AdActivityX"))
        assertNull(rules.adScreen("AdActivity"))
    }

    @Test
    fun `sponsored labels match per package in any language`() {
        assertTrue(rules.isSponsoredLabel("com.instagram.android", "Sponsored"))
        assertTrue(rules.isSponsoredLabel("com.instagram.android", " SPONSORED "))
        assertTrue(rules.isSponsoredLabel("com.instagram.android", "ممول"))
        assertFalse(rules.isSponsoredLabel("com.instagram.android", "Sponsored by my friend"))
        assertFalse(rules.isSponsoredLabel("com.facebook.katana", "Sponsored"))
        assertTrue(rules.hasSponsoredRules("com.instagram.android"))
        assertFalse(rules.hasSponsoredRules("com.example"))
    }

    @Test
    fun `short video signals`() {
        assertTrue(rules.isShortVideoWindow("com.zhiliaoapp.musically", "com.ss.android.ugc.aweme.main.MainActivity"))
        assertFalse(rules.isShortVideoWindow("com.instagram.android", "com.ss.android.ugc.aweme.main.MainActivity"))
        assertTrue(rules.isShortVideoNode("com.instagram.android", node(id = "com.instagram.android:id/clips_viewer_view_pager")))
        assertTrue(rules.isShortVideoNode("com.instagram.android", node(desc = "reels PLAYER")))
        assertFalse(rules.isShortVideoNode("com.instagram.android", node(id = "com.instagram.android:id/feed")))
        assertFalse(rules.isShortVideoNode("com.example", node(id = "com.instagram.android:id/clips_viewer_view_pager")))
        assertTrue(rules.hasShortVideoRules("com.zhiliaoapp.musically"))
    }

    @Test
    fun `close labels and symbols match in any language`() {
        assertTrue(rules.isCloseLabel("close"))
        assertTrue(rules.isCloseLabel("Skip Ad"))
        assertTrue(rules.isCloseLabel("إغلاق"))
        assertTrue(rules.isCloseLabel("×"))
        assertFalse(rules.isCloseLabel("Install"))
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "com.x:id/close, true",
        "com.x:id/iv_close, true",
        "com.x:id/closeButton, true",
        "com.x:id/btnSkip, true",
        "com.x:id/skip_ad_text, true",
        "com.x:id/closed_captions, false",
        "com.x:id/install, false",
        "close, true",
    )
    fun `close view ids match whole words`(
        viewId: String,
        expected: Boolean,
    ) {
        assertEquals(expected, rules.isCloseViewId(viewId))
    }

    @Test
    fun `app older than minAppVersion is rejected first`() {
        val e = assertThrows<AdRulesException> { AdRules.parse(BASE, appVersionCode = 1) }
        assertEquals(Reason.APP_TOO_OLD, e.reason)
        val newer = BASE.replace("\"version\": 3,", "\"version\": 3, \"futureField\": true,")
        assertEquals(Reason.APP_TOO_OLD, assertThrows<AdRulesException> { AdRules.parse(newer, 1) }.reason)
    }

    @Test
    fun `text that is not json is rejected`() {
        assertEquals(Reason.MALFORMED, assertThrows<AdRulesException> { AdRules.parse("{", 2) }.reason)
        assertEquals(Reason.MALFORMED, assertThrows<AdRulesException> { AdRules.parse("[]", 2) }.reason)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            """unknown key | "version": 3, | "version": 3, "extra": 1,""",
            """version not a number | "version": 3, | "version": "three",""",
            """missing closeSymbols | "closeSymbols": ["×"], | ''""",
            """null list | "closeSymbols": ["×"], | "closeSymbols": null,""",
        ],
    )
    fun `malformed files are rejected`(
        case: String,
        find: String,
        replace: String,
    ) {
        val e = assertThrows<AdRulesException> { AdRules.parse(mutate(find, replace), 2) }
        assertEquals(Reason.MALFORMED, e.reason, "$case: ${e.message}")
    }

    @Test
    fun `empty ad screen list is rejected`() {
        val json =
            BASE.replace(
                Regex("\"adScreens\": \\[.*?],\n  \"sponsored\"", RegexOption.DOT_MATCHES_ALL),
                "\"adScreens\": [],\n  \"sponsored\"",
            )
        require(json != BASE)
        assertEquals(Reason.INVALID, assertThrows<AdRulesException> { AdRules.parse(json, 2) }.reason)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            """version zero | "version": 3, | "version": 0,""",
            """bad class name | "a.b.Full" | "a b.Full"""",
            """class without package | "a.b.Full" | "Full"""",
            """duplicate class | "a.b.Full" | "com.google.android.gms.ads.AdActivity"""",
            """duplicate sdk | "sdk": "Pangle" | "sdk": "AdMob"""",
            """bad package | "com.zhiliaoapp.musically" | "tiktok"""",
            """bad language code | "en": ["Sponsored"] | "EN": ["Sponsored"]""",
            """empty label list | "ar": ["إغلاق"] | "ar": []""",
            """label with edge spaces | "en": ["Sponsored"] | "en": ["Sponsored "]""",
            """duplicate after normalize | "en": ["Sponsored"] | "en": ["Sponsored", "SPONSORED"]""",
            """label only marks | "en": ["Sponsored"] | "en": ["·"]""",
            """bad view id | "com.instagram.android:id/clips_viewer_view_pager" | "clips_viewer_view_pager"""",
            """short video no signals | "classNames": ["com.ss.android.ugc.aweme.main.MainActivity"] | "classNames": []""",
            """close labels without en | "en": ["Close", "Skip ad"], | "fr": ["Fermer"],""",
            """uppercase id word | "close", "skip" | "Close", "skip"""",
            """blank app name | "app": "Reels" | "app": " """",
        ],
    )
    fun `invalid files are rejected`(
        case: String,
        find: String,
        replace: String,
    ) {
        val e = assertThrows<AdRulesException> { AdRules.parse(mutate(find, replace), 2) }
        assertEquals(Reason.INVALID, e.reason, "$case: ${e.message}")
    }

    @Test
    fun `the shipped ad_rules json is valid`() {
        val shipped = AdRulesFixture.shipped()
        assertTrue(shipped.version >= 1)
        assertEquals(1, shipped.minAppVersion)
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "Google AdMob, com.google.android.gms.ads.AdActivity",
        "Unity Ads, com.unity3d.services.ads.adunit.AdUnitActivity",
        "Meta Audience Network, com.facebook.ads.AudienceNetworkActivity",
        "AppLovin, com.applovin.adview.AppLovinFullscreenActivity",
        "ironSource, com.ironsource.sdk.controller.ControllerActivity",
        "Liftoff Vungle, com.vungle.ads.internal.ui.VungleActivity",
        "Mintegral, com.mbridge.msdk.activity.MBCommonActivity",
        "Pangle, com.bytedance.sdk.openadsdk.activity.TTFullScreenVideoActivity",
    )
    fun `the shipped file covers the main ad SDKs`(
        sdk: String,
        className: String,
    ) {
        assertEquals(sdk, AdRulesFixture.shipped().adScreen(className)?.sdk)
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(
        "com.instagram.android, Sponsored",
        "com.instagram.android, مُموَّل",
        "com.instagram.android, Sponsorisé",
        "com.instagram.android, Sponsorlu",
        "com.instagram.android, Bersponsor",
        "com.instagram.android, Ditaja",
        "com.instagram.android, سپانسر شدہ",
        "com.facebook.katana, Sponsored",
        "com.facebook.katana, ممول",
        "com.facebook.katana, SPONSORISÉ",
        "com.facebook.katana, Sponsorlu",
        "com.facebook.katana, Bersponsor",
        "com.facebook.katana, Ditaja",
        "com.facebook.katana, سپانسر شدہ",
    )
    fun `the shipped file has Sponsored labels per language`(
        packageName: String,
        label: String,
    ) {
        assertTrue(AdRulesFixture.shipped().isSponsoredLabel(packageName, label))
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource("Close", "Skip ad", "×", "✕", "إغلاق", "تخطي الإعلان", "Fermer", "Kapat", "Tutup", "Lewati iklan", "Langkau")
    fun `the shipped file has close labels`(label: String) {
        assertTrue(AdRulesFixture.shipped().isCloseLabel(label))
    }

    @Test
    fun `the shipped file has short video signals for the four apps`() {
        val shipped = AdRulesFixture.shipped()
        listOf("com.google.android.youtube", "com.instagram.android", "com.facebook.katana", "com.zhiliaoapp.musically")
            .forEach { assertTrue(shipped.hasShortVideoRules(it), it) }
    }

    private fun mutate(
        find: String,
        replace: String,
    ): String {
        require(find in BASE) { "fixture does not contain: $find" }
        return BASE.replaceFirst(find, replace)
    }

    companion object {
        val BASE =
            """
            {
              "version": 3,
              "minAppVersion": 2,
              "adScreens": [
                { "sdk": "AdMob", "classNames": ["com.google.android.gms.ads.AdActivity"] },
                { "sdk": "Pangle", "classNames": ["a.b.Full"], "rewardedClassNames": ["a.b.Reward"] }
              ],
              "sponsored": [
                {
                  "app": "Instagram",
                  "packages": ["com.instagram.android"],
                  "labels": { "en": ["Sponsored"], "ar": ["مُموَّل"] }
                }
              ],
              "shortVideo": [
                {
                  "app": "Reels",
                  "packages": ["com.instagram.android"],
                  "viewIds": ["com.instagram.android:id/clips_viewer_view_pager"],
                  "contentDescriptions": ["Reels player"]
                },
                {
                  "app": "TikTok",
                  "packages": ["com.zhiliaoapp.musically"],
                  "classNames": ["com.ss.android.ugc.aweme.main.MainActivity"]
                }
              ],
              "closeLabels": { "en": ["Close", "Skip ad"], "ar": ["إغلاق"] },
              "closeSymbols": ["×"],
              "closeViewIdWords": ["close", "skip"]
            }
            """.trimIndent()
    }
}

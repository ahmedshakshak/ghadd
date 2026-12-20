package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.RiskLevel.HIGH
import com.ghadd.core.model.RiskLevel.NORMAL
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.RiskEvaluator.Companion.DNS_HINT_MILLIS
import com.ghadd.core.policy.RiskEvaluator.Companion.SHORT_VIDEO_HIGH_MILLIS
import com.ghadd.core.policy.RiskEvent.DnsAdDomain
import com.ghadd.core.policy.RiskEvent.Scrolled
import com.ghadd.core.policy.RiskEvent.TreeSnapshot
import com.ghadd.core.policy.RiskEvent.WindowChanged
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource

class RiskEvaluatorTest {
    private val rules = AdRules.parse(AdRulesTest.BASE, appVersionCode = 2)

    private fun evaluator(
        mode: ShieldMode = ShieldMode.SMART_STRICT,
        api: Int = 34,
    ) = RiskEvaluator(rules, mode, api)

    private fun assertRisk(
        expected: RiskAssessment,
        actual: RiskAssessment,
    ) = assertEquals(expected, actual)

    private fun high(
        reason: RiskReason,
        until: Long? = null,
    ) = RiskAssessment(HIGH, reason, until)

    private fun normal(reason: RiskReason = RiskReason.NONE) = RiskAssessment(NORMAL, reason, null)

    private fun hint(until: Long) = RiskAssessment(NORMAL, RiskReason.DNS_AD_HINT, until)

    private val adWindow = WindowChanged(0, GAME, "com.google.android.gms.ads.AdActivity")
    private val sponsoredTree = node(node(node(text = "Sponsored")), id = "com.instagram.android:id/feed")
    private val reelsTree = node(node(id = "com.instagram.android:id/clips_viewer_view_pager"))

    @Test
    fun `smart strict with no trigger is normal`() {
        assertRisk(normal(), evaluator().assess(0))
        assertRisk(normal(), evaluator().onEvent(WindowChanged(0, GAME, "com.game.MainActivity")))
    }

    @Test
    fun `blur mode never raises risk but still tracks the ad window`() {
        val risk = evaluator(ShieldMode.BLUR)
        assertRisk(normal(RiskReason.BLUR_MODE), risk.onEvent(adWindow))
        assertRisk(normal(RiskReason.BLUR_MODE), risk.onEvent(DnsAdDomain(1, "ads.example")))
        assertEquals("AdMob", risk.currentAdScreen?.sdk)
    }

    @ParameterizedTest
    @ValueSource(ints = [30, 31, 32, 33])
    fun `android 11 to 13 fall back to blur, except for a full-screen ad`(api: Int) {
        val smart = evaluator(api = api)
        assertRisk(normal(RiskReason.COVER_FIRST_UNSUPPORTED), smart.onEvent(WindowChanged(0, GAME, "com.game.MainActivity")))
        val strict = evaluator(ShieldMode.STRICT_EVERYWHERE, api)
        assertRisk(normal(RiskReason.COVER_FIRST_UNSUPPORTED), strict.assess(0))
        // Decision 0060: both cover-first modes cover a full-screen ad, then peek at it.
        assertRisk(high(RiskReason.AD_SCREEN), smart.onEvent(adWindow))
        assertRisk(high(RiskReason.AD_SCREEN), strict.onEvent(adWindow))
        assertRisk(normal(RiskReason.COVER_FIRST_UNSUPPORTED), smart.onEvent(WindowChanged(10, GAME, "com.game.MainActivity")))
    }

    @ParameterizedTest
    @ValueSource(ints = [30, 33])
    fun `android 11 to 13 cover no ad in blur after it shows, with ads off, or without ad covering`(api: Int) {
        assertRisk(normal(RiskReason.BLUR_MODE), evaluator(ShieldMode.BLUR, api).onEvent(adWindow))
        val off = evaluator(api = api).apply { coverAds = false }
        assertRisk(normal(RiskReason.COVER_FIRST_UNSUPPORTED), off.onEvent(adWindow))
        val noAds = RiskEvaluator(rules, ShieldMode.SMART_STRICT, api, adCoverAllowed = false)
        assertEquals(NORMAL, noAds.onEvent(adWindow).level)
    }

    @ParameterizedTest
    @ValueSource(ints = [34, 35, 36, 37])
    fun `strict everywhere is always high on android 14 and up`(api: Int) {
        val risk = evaluator(ShieldMode.STRICT_EVERYWHERE, api)
        assertRisk(high(RiskReason.STRICT_EVERYWHERE), risk.assess(0))
        assertRisk(high(RiskReason.STRICT_EVERYWHERE), risk.onEvent(WindowChanged(5, GAME, "com.game.Main")))
    }

    @Test
    fun `ad window is high until another window comes to the front`() {
        val risk = evaluator()
        assertRisk(high(RiskReason.AD_SCREEN), risk.onEvent(adWindow))
        assertRisk(high(RiskReason.AD_SCREEN), risk.assess(60_000))
        assertRisk(normal(), risk.onEvent(WindowChanged(61_000, GAME, "com.game.MainActivity")))
        assertEquals(null, risk.currentAdScreen)
    }

    @Test
    fun `rewarded ad windows are reported`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, GAME, "a.b.Reward"))
        assertEquals(AdScreenMatch("Pangle", rewarded = true), risk.currentAdScreen)
    }

    @Test
    fun `sponsored label is high while it is on screen`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(high(RiskReason.SPONSORED_POST), risk.onEvent(TreeSnapshot(10, INSTAGRAM, sponsoredTree)))
        assertRisk(normal(), risk.onEvent(TreeSnapshot(20, INSTAGRAM, node(node(text = "Hello")))))
    }

    @Test
    fun `sponsored label in a content description counts`() {
        val risk = evaluator()
        val tree = node(node(desc = "مُموَّل"))
        assertRisk(high(RiskReason.SPONSORED_POST), risk.onEvent(TreeSnapshot(0, INSTAGRAM, tree)))
    }

    @Test
    fun `sponsored text in an app without rules is ignored`() {
        val risk = evaluator()
        assertRisk(normal(), risk.onEvent(TreeSnapshot(0, "com.example.news", sponsoredTree)))
    }

    @Test
    fun `short video window starts a timed high`() {
        val risk = evaluator()
        val start = risk.onEvent(WindowChanged(1_000, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity"))
        val until = 1_000 + SHORT_VIDEO_HIGH_MILLIS
        assertRisk(high(RiskReason.SHORT_VIDEO_START, until), start)
        assertRisk(high(RiskReason.SHORT_VIDEO_START, until), risk.assess(until - 1))
        assertRisk(normal(), risk.assess(until))
    }

    @Test
    fun `each scroll on a short video player starts the next video`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity"))
        assertRisk(normal(), risk.assess(5_000))
        val next = risk.onEvent(Scrolled(5_000, TIKTOK))
        assertRisk(high(RiskReason.SHORT_VIDEO_START, 5_000 + SHORT_VIDEO_HIGH_MILLIS), next)
    }

    @Test
    fun `reels found in the tree start a video once, then scrolls do`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(high(RiskReason.SHORT_VIDEO_START, SHORT_VIDEO_HIGH_MILLIS), risk.onEvent(TreeSnapshot(0, INSTAGRAM, reelsTree)))
        assertRisk(normal(), risk.onEvent(TreeSnapshot(3_000, INSTAGRAM, reelsTree)))
        assertRisk(high(RiskReason.SHORT_VIDEO_START, 4_000 + SHORT_VIDEO_HIGH_MILLIS), risk.onEvent(Scrolled(4_000, INSTAGRAM)))
    }

    @Test
    fun `a hidden reels page under the feed is not a short video`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        val feed =
            node(
                node(desc = "reels tray container"),
                node(id = "com.instagram.android:id/clips_viewer_view_pager", visible = false),
            )
        assertRisk(normal(), risk.onEvent(TreeSnapshot(100, INSTAGRAM, feed)))
        assertRisk(normal(), risk.onEvent(Scrolled(200, INSTAGRAM)))
        assertRisk(normal(), risk.onEvent(Scrolled(3_000, INSTAGRAM)))
    }

    @Test
    fun `a small reels view is not the player in front`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        val window = BoundingBox(0f, 0f, 1080f, 2400f)
        val shelf =
            node(
                node(
                    id = "com.instagram.android:id/clips_video_container",
                    bounds = BoundingBox(0f, 800f, 1080f, 1300f),
                ),
            )
        assertRisk(normal(), risk.onEvent(TreeSnapshot(100, INSTAGRAM, shelf, window)))
        assertRisk(normal(), risk.onEvent(Scrolled(200, INSTAGRAM)))
    }

    @Test
    fun `a visible full reels player still starts a short video`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        val window = BoundingBox(0f, 0f, 1080f, 2400f)
        assertRisk(
            high(RiskReason.SHORT_VIDEO_START, SHORT_VIDEO_HIGH_MILLIS),
            risk.onEvent(TreeSnapshot(0, INSTAGRAM, reelsTree, window)),
        )
    }

    @Test
    fun `scrolling outside a short video player does nothing`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(normal(), risk.onEvent(Scrolled(100, INSTAGRAM)))
        risk.onEvent(TreeSnapshot(200, INSTAGRAM, reelsTree))
        risk.onEvent(TreeSnapshot(5_000, INSTAGRAM, node(node(text = "Home"))))
        assertRisk(normal(), risk.onEvent(Scrolled(6_000, INSTAGRAM)))
    }

    /** Item 15c: a DNS hint alone raised a full cover and dropped it twice in 3 s (CapCut, 18:05:33). */
    @Test
    fun `dns ad lookup is a short hint that never makes the risk HIGH`() {
        val risk = evaluator()
        val until = 10_000 + DNS_HINT_MILLIS
        assertRisk(hint(until), risk.onEvent(DnsAdDomain(10_000, "googleads.g.doubleclick.net")))
        assertRisk(hint(until), risk.assess(until - 1))
        assertTrue(risk.adHintActive(until - 1))
        assertRisk(normal(), risk.assess(until))
        assertFalse(risk.adHintActive(until))
    }

    @Test
    fun `a late dns event that already expired changes nothing`() {
        val risk = evaluator()
        risk.onEvent(DnsAdDomain(1_000, "ads.example"))
        assertRisk(normal(), risk.assess(1_000 + DNS_HINT_MILLIS + 500))
    }

    @Test
    fun `a later dns event extends the hint`() {
        val risk = evaluator()
        risk.onEvent(DnsAdDomain(1_000, "a.example"))
        risk.onEvent(DnsAdDomain(2_000, "b.example"))
        risk.onEvent(DnsAdDomain(1_500, "c.example"))
        assertRisk(hint(2_000 + DNS_HINT_MILLIS), risk.assess(4_500))
    }

    @Test
    fun `stronger triggers win and timed ones fall through in order`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity"))
        risk.onEvent(DnsAdDomain(1_000, "ads.example"))
        assertEquals(RiskReason.SHORT_VIDEO_START, risk.assess(1_500).reason)
        assertRisk(hint(1_000 + DNS_HINT_MILLIS), risk.assess(2_500))
        assertEquals(RiskReason.AD_SCREEN, risk.onEvent(WindowChanged(2_600, TIKTOK, "a.b.Full")).reason)
    }

    @Test
    fun `switching apps clears screen triggers but keeps the dns hint`() {
        val risk = evaluator()
        risk.onEvent(TreeSnapshot(0, INSTAGRAM, sponsoredTree))
        risk.onEvent(DnsAdDomain(0, "ads.example"))
        risk.onEvent(WindowChanged(100, GAME, "com.game.MainActivity"))
        assertRisk(hint(DNS_HINT_MILLIS), risk.assess(200))
        assertRisk(normal(), risk.assess(DNS_HINT_MILLIS))
    }

    @Test
    fun `a snapshot of an app that is not in front is ignored`() {
        val risk = evaluator()
        risk.onEvent(WindowChanged(0, GAME, "com.game.MainActivity"))
        assertRisk(normal(), risk.onEvent(TreeSnapshot(10, INSTAGRAM, sponsoredTree)))
    }

    @ParameterizedTest
    @EnumSource(value = ShieldMode::class, names = ["BLUR", "STRICT_EVERYWHERE"])
    fun `only smart strict reads the tree`(mode: ShieldMode) {
        val counting = CountingNode()
        evaluator(mode).onEvent(TreeSnapshot(0, INSTAGRAM, counting))
        assertEquals(0, counting.childReads)
        evaluator().onEvent(TreeSnapshot(0, INSTAGRAM, counting))
        assertTrue(counting.childReads > 0)
    }

    @Test
    fun `mode can change at runtime`() {
        val risk = evaluator()
        risk.onEvent(adWindow)
        risk.mode = ShieldMode.BLUR
        assertRisk(normal(RiskReason.BLUR_MODE), risk.assess(1))
        risk.mode = ShieldMode.SMART_STRICT
        assertRisk(high(RiskReason.AD_SCREEN), risk.assess(2))
    }

    // Decision 0047: the user switches parts of the shield off.

    @ParameterizedTest
    @EnumSource(value = ShieldMode::class, names = ["SMART_STRICT", "STRICT_EVERYWHERE"])
    fun `with cover ads off an ad window is no trigger, but strict everywhere still covers every change`(mode: ShieldMode) {
        val risk = evaluator(mode).apply { coverAds = false }
        val expected = if (mode == ShieldMode.STRICT_EVERYWHERE) high(RiskReason.STRICT_EVERYWHERE) else normal()
        assertRisk(expected, risk.onEvent(adWindow))
        // The ad window is still known, for the debug log.
        assertEquals("AdMob", risk.currentAdScreen?.sdk)
        risk.coverAds = true
        val back = if (mode == ShieldMode.STRICT_EVERYWHERE) RiskReason.STRICT_EVERYWHERE else RiskReason.AD_SCREEN
        assertEquals(back, risk.assess(1).reason)
    }

    @Test
    fun `with sponsored posts off a sponsored label is no trigger and the tree is not walked for it`() {
        val risk = evaluator().apply { coverFirstSponsored = false }
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(normal(), risk.onEvent(TreeSnapshot(10, INSTAGRAM, sponsoredTree)))
        risk.coverFirstSponsored = true
        assertRisk(high(RiskReason.SPONSORED_POST), risk.onEvent(TreeSnapshot(20, INSTAGRAM, sponsoredTree)))
        risk.coverFirstSponsored = false
        assertRisk(normal(), risk.assess(30))
    }

    @Test
    fun `with the start of reels and shorts off a new short video is no trigger`() {
        val risk = evaluator().apply { coverFirstShortVideoStart = false }
        assertRisk(normal(), risk.onEvent(WindowChanged(1_000, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity")))
        assertRisk(normal(), risk.onEvent(Scrolled(2_000, TIKTOK)))
        risk.onEvent(WindowChanged(3_000, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(normal(), risk.onEvent(TreeSnapshot(3_100, INSTAGRAM, reelsTree)))
        // A sponsored label still counts: the two switches are separate.
        assertRisk(high(RiskReason.SPONSORED_POST), risk.onEvent(TreeSnapshot(3_200, INSTAGRAM, sponsoredTree)))
    }

    @Test
    fun `with both risky moments off smart strict reads no tree`() {
        val risk =
            evaluator().apply {
                coverFirstSponsored = false
                coverFirstShortVideoStart = false
            }
        val counting = CountingNode()
        risk.onEvent(TreeSnapshot(0, INSTAGRAM, counting))
        assertEquals(0, counting.childReads)
        assertRisk(high(RiskReason.AD_SCREEN), risk.onEvent(WindowChanged(10, GAME, "com.google.android.gms.ads.AdActivity")))
    }

    // Decision 0059: "Hide people while scrolling" off. Risk rises only in a special case, as with the switch on.

    @Test
    fun `with the switch off smart strict raises risk only in a special case, as with the switch on`() {
        val risk = evaluator().apply { hidePeople = false }
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.assess(0))
        assertNull(risk.specialCase)
        risk.onEvent(DnsAdDomain(10, "ads.example"))
        assertFalse(risk.adHintActive(20), "nothing to check sooner outside a special case")
        // A Reels window: its start covers first, and the special case lasts while the player shows.
        assertRisk(
            high(RiskReason.SHORT_VIDEO_START, 1_000 + SHORT_VIDEO_HIGH_MILLIS),
            risk.onEvent(WindowChanged(1_000, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity")),
        )
        assertEquals(SpecialCase.SHORT_VIDEO, risk.specialCase)
        assertTrue(risk.adHintActive(1_000), "the dns hint counts inside a special case")
        assertRisk(normal(), risk.assess(5_000))
        assertEquals(SpecialCase.SHORT_VIDEO, risk.specialCase, "the player still shows after its start")
        assertRisk(high(RiskReason.SHORT_VIDEO_START, 6_000 + SHORT_VIDEO_HIGH_MILLIS), risk.onEvent(Scrolled(6_000, TIKTOK)))
        // A Sponsored label in a feed. With no frame it covers the window, as with the switch on.
        risk.onEvent(WindowChanged(7_000, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertNull(risk.specialCase)
        assertRisk(high(RiskReason.SPONSORED_POST), risk.onEvent(TreeSnapshot(7_100, INSTAGRAM, sponsoredTree)))
        assertEquals(SpecialCase.SPONSORED, risk.specialCase)
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.onEvent(TreeSnapshot(7_200, INSTAGRAM, node())))
        assertNull(risk.specialCase)
        // A full-screen ad.
        assertRisk(high(RiskReason.AD_SCREEN), risk.onEvent(WindowChanged(8_000, GAME, "com.google.android.gms.ads.AdActivity")))
        assertEquals(SpecialCase.AD, risk.specialCase)
        risk.coverAds = false
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.assess(8_100))
        assertNull(risk.specialCase)
    }

    @Test
    fun `with the switch off the reels player is a special case while it shows, and only then`() {
        val risk = evaluator().apply { hidePeople = false }
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        risk.onEvent(TreeSnapshot(10, INSTAGRAM, reelsTree))
        assertEquals(SpecialCase.SHORT_VIDEO, risk.specialCase)
        assertRisk(normal(), risk.assess(5_000))
        // The player is gone: the special case ends.
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.onEvent(TreeSnapshot(5_100, INSTAGRAM, node())))
        assertNull(risk.specialCase)
        // With its row off the player is no special case.
        risk.coverFirstShortVideoStart = false
        risk.onEvent(TreeSnapshot(5_200, INSTAGRAM, reelsTree))
        assertNull(risk.specialCase)
    }

    @Test
    fun `with the switch off cover every change first covers only a full-screen ad, as with the switch on`() {
        val risk = evaluator(ShieldMode.STRICT_EVERYWHERE).apply { hidePeople = false }
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.onEvent(WindowChanged(0, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity")))
        assertNull(risk.specialCase, "the risky-moment rows apply only in cover risky moments first")
        val counting = CountingNode()
        risk.onEvent(TreeSnapshot(10, TIKTOK, counting))
        assertEquals(0, counting.childReads, "no tree walk")
        assertRisk(high(RiskReason.STRICT_EVERYWHERE), risk.onEvent(adWindow))
        assertEquals(SpecialCase.AD, risk.specialCase)
    }

    @Test
    fun `with the switch off blur after it shows has no special case`() {
        val risk = evaluator(ShieldMode.BLUR).apply { hidePeople = false }
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.onEvent(adWindow))
        assertNull(risk.specialCase)
    }

    @Test
    fun `with the switch off android 11 to 13 have only the full-screen ad`() {
        val risk = evaluator(api = 33).apply { hidePeople = false }
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.onEvent(WindowChanged(0, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity")))
        assertNull(risk.specialCase)
        assertRisk(high(RiskReason.AD_SCREEN), risk.onEvent(adWindow))
        assertEquals(SpecialCase.AD, risk.specialCase)
    }

    @ParameterizedTest
    @EnumSource(ShieldMode::class)
    fun `inside a special case the switch changes nothing`(mode: ShieldMode) {
        val on = evaluator(mode)
        val off = evaluator(mode).apply { hidePeople = false }
        for (risk in listOf(on, off)) risk.onEvent(adWindow)
        assertEquals(on.specialCase, off.specialCase)
        if (off.specialCase != null) assertRisk(on.assess(1), off.assess(1))
    }

    // Decision 0011 fallback: a build that may not cover ads (AD_COVER_ALLOWED false).

    private fun noAdCover(mode: ShieldMode = ShieldMode.SMART_STRICT) = RiskEvaluator(rules, mode, 34, adCoverAllowed = false)

    @Test
    fun `without ad covering an ad window is a hint that makes the shield check sooner`() {
        val risk = noAdCover()
        assertRisk(normal(RiskReason.AD_HINT), risk.onEvent(adWindow))
        assertTrue(risk.adSignalHint)
        assertTrue(risk.adHintActive(100_000), "lasts while the ad window is in front")
        assertEquals("AdMob", risk.currentAdScreen?.sdk)
        assertRisk(normal(), risk.onEvent(WindowChanged(10, GAME, "com.game.MainActivity")))
        assertFalse(risk.adHintActive(20))
    }

    @Test
    fun `without ad covering a sponsored label is a hint, not a cover first`() {
        val risk = noAdCover()
        risk.onEvent(WindowChanged(0, INSTAGRAM, "com.instagram.mainactivity.MainActivity"))
        assertRisk(normal(RiskReason.AD_HINT), risk.onEvent(TreeSnapshot(10, INSTAGRAM, sponsoredTree)))
        assertTrue(risk.adHintActive(20))
        // The user's Sponsored switch still decides whether the label is read at all.
        risk.coverFirstSponsored = false
        assertRisk(normal(), risk.assess(30))
        assertFalse(risk.adHintActive(30))
    }

    @Test
    fun `without ad covering the start of a reel still covers first, and a dns lookup stays a hint`() {
        val risk = noAdCover()
        assertRisk(
            high(RiskReason.SHORT_VIDEO_START, 1_000 + SHORT_VIDEO_HIGH_MILLIS),
            risk.onEvent(WindowChanged(1_000, TIKTOK, "com.ss.android.ugc.aweme.main.MainActivity")),
        )
        risk.onEvent(DnsAdDomain(5_000, "ads.example"))
        assertRisk(hint(5_000 + DNS_HINT_MILLIS), risk.assess(5_100))
    }

    @ParameterizedTest
    @EnumSource(ShieldMode::class)
    fun `without ad covering no mode covers a full-screen ad for being an ad`(mode: ShieldMode) {
        val risk = noAdCover(mode)
        val expected =
            when (mode) {
                ShieldMode.BLUR -> normal(RiskReason.BLUR_MODE)
                // Strict everywhere covers every change first: the mode, not the ad.
                ShieldMode.STRICT_EVERYWHERE -> high(RiskReason.STRICT_EVERYWHERE)
                ShieldMode.SMART_STRICT -> normal(RiskReason.AD_HINT)
            }
        assertRisk(expected, risk.onEvent(adWindow))
        assertTrue(risk.adHintActive(1))
        // Stored switch-off settings cover nothing either: no ad is a special case here (decision 0059).
        risk.hidePeople = false
        assertNull(risk.specialCase)
        assertRisk(normal(RiskReason.PEOPLE_OFF), risk.assess(2))
    }

    @Test
    fun `shipped rules flag an admob interstitial`() {
        val risk = RiskEvaluator(AdRulesFixture.shipped(), ShieldMode.SMART_STRICT, 34)
        assertRisk(high(RiskReason.AD_SCREEN), risk.onEvent(adWindow))
    }

    private class CountingNode : UiNode {
        var childReads = 0
        override val text: String? = null
        override val contentDescription: String? = null
        override val viewIdResourceName: String? = null
        override val className: String? = null
        override val isClickable = false
        override val boundsInScreen = BoundingBox(0f, 0f, 1f, 1f)
        override val children: List<UiNode>
            get() {
                childReads++
                return emptyList()
            }
    }

    private companion object {
        const val GAME = "com.game"
        const val INSTAGRAM = "com.instagram.android"
        const val TIKTOK = "com.zhiliaoapp.musically"
    }
}

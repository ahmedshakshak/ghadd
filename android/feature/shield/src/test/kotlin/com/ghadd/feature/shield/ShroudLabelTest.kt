package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.CoverState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Phone review item 18: a large cover says why the screen is covered. */
class ShroudLabelTest {
    private val now = 100_000L

    @Test
    fun `an ad being checked says so and counts down to the open edges`() {
        assertEquals(
            ShroudLabel(LabelText.AD_CHECKING, LabelNote.EDGES_OPEN_IN, 24),
            ShroudLabels.ad(CoverState.Covered, flagged = false, nextChangeAtMillis = now + 23_001, nowMillis = now),
        )
        assertEquals(ShroudLabel(LabelText.AD_CHECKING), ShroudLabels.ad(CoverState.Covered, false, null, now))
    }

    @Test
    fun `a flagged ad stays covered, with the way out as a note`() {
        val button = BoundingBox(980f, 60f, 1060f, 140f)
        assertEquals(
            ShroudLabel(LabelText.AD_STAYS_COVERED, LabelNote.CLOSE_BUTTON),
            ShroudLabels.ad(CoverState.CloseButtonCutout(button), flagged = true, nextChangeAtMillis = null, nowMillis = now),
        )
        assertEquals(
            ShroudLabel(LabelText.AD_STAYS_COVERED, LabelNote.EDGES_OPEN_IN, 5),
            ShroudLabels.ad(CoverState.Covered, flagged = true, nextChangeAtMillis = now + 5_000, nowMillis = now),
        )
        assertEquals(ShroudLabel(LabelText.AD_STAYS_COVERED), ShroudLabels.ad(CoverState.EdgesUncovered, true, null, now))
        assertEquals(
            ShroudLabel(LabelText.AD_STAYS_COVERED, LabelNote.AD_ENDS_IN, 42),
            ShroudLabels.ad(CoverState.RewardedCountdown(41_500), flagged = true, nextChangeAtMillis = now + 41_500, nowMillis = now),
        )
    }

    @Test
    fun `a shown ad and covers for one person have no label`() {
        assertNull(ShroudLabels.ad(CoverState.Revealed, false, null, now))
        assertNull(ShroudLabels.ad(CoverState.Ended, true, null, now))
        // A person's patch is no shroud: the scene has no place for text there.
        assertNull(OverlayScene(HideStyle.COVER, listOf(Patch(1, BoundingBox(0f, 0f, 10f, 10f)))).shroud)
    }

    @Test
    fun `cover-first says checking, Strict everywhere more briefly`() {
        assertEquals(ShroudLabel(LabelText.CHECKING_FOR_YOU), ShroudLabels.coverFirst(ShieldMode.SMART_STRICT))
        assertEquals(ShroudLabel(LabelText.CHECKING), ShroudLabels.coverFirst(ShieldMode.STRICT_EVERYWHERE))
        assertEquals(ShroudLabel(LabelText.PROTECTED), ShroudLabels.protectedScreen)
    }

    /** The label sits in the middle of the cover, never on a cut-out, and inside the cover. */
    @Test
    fun `the label is centred and moves off a close-button cut-out`() {
        // Pixel 7 emulator, app area below the 136 px status bar and above the 126 px buttons.
        val shroud = BoundingBox(0f, 136f, 1080f, 2274f)
        val centred = OverlayLayout.labelRect(shroud, emptyList(), 800f, 300f, 63f)!!
        assertEquals(BoundingBox(140f, 1055f, 940f, 1355f), centred)
        // A close button in the middle of the ad: the label goes just below it.
        val middle = BoundingBox(400f, 1000f, 680f, 1200f)
        val moved = OverlayLayout.labelRect(shroud, listOf(middle), 800f, 300f, 63f)!!
        assertEquals(1263f, moved.top)
        assertEquals(0f, moved.intersection(middle))
        // Too small a cover: no text.
        assertNull(OverlayLayout.labelRect(BoundingBox(0f, 0f, 500f, 200f), emptyList(), 800f, 300f, 63f))
    }

    /** RTL: Arabic ads put the close button top left; the centred label is the same either way. */
    @Test
    fun `a close button at either top corner leaves the centred label alone`() {
        val shroud = BoundingBox(0f, 136f, 1080f, 2274f)
        val left = BoundingBox(20f, 160f, 140f, 280f)
        val right = BoundingBox(940f, 160f, 1060f, 280f)
        val a = OverlayLayout.labelRect(shroud, listOf(left), 800f, 300f, 63f)
        val b = OverlayLayout.labelRect(shroud, listOf(right), 800f, 300f, 63f)
        assertEquals(a, b)
        assertEquals(1055f, a!!.top)
    }

    /** Both languages have every label, and no label names screen content. The countdowns are plurals (decision 0050). */
    @Test
    fun `English and Arabic labels match`() {
        val en = File("src/main/res/values/strings.xml").readText()
        val ar = File("src/main/res/values-ar/strings.xml").readText()
        assertEquals(6, labels(en).size)
        assertEquals(labels(en).keys, labels(ar).keys)
        assertTrue(labels(en).values.none { it.contains('%') })
        assertTrue(labels(ar).values.none { it.contains('%') })
        assertTrue(labels(ar).values.all { text -> text.any { it in '؀'..'ۿ' } })
        val countdowns = setOf("shield_label_edges_open_in", "shield_label_ad_ends_in")
        assertEquals(countdowns, plurals(en).keys)
        assertEquals(countdowns, plurals(ar).keys)
        for (key in countdowns) {
            assertEquals(setOf("one", "other"), plurals(en).getValue(key).keys)
            assertEquals(setOf("zero", "one", "two", "few", "many", "other"), plurals(ar).getValue(key).keys)
        }
        val edges = plurals(ar).getValue("shield_label_edges_open_in")
        assertEquals("تنكشف أطراف الإعلان بعد 24 ثانية", String.format(java.util.Locale.ROOT, edges.getValue("many"), 24))
        assertEquals("تنكشف أطراف الإعلان بعد 5 ثوانٍ", String.format(java.util.Locale.ROOT, edges.getValue("few"), 5))
    }

    private fun labels(xml: String): Map<String, String> =
        Regex("""<string name="(shield_label_[a-z_]+)">([^<]*)</string>""")
            .findAll(xml)
            .associate { it.groupValues[1] to it.groupValues[2] }

    private fun plurals(xml: String): Map<String, Map<String, String>> =
        Regex("""<plurals name="(shield_label_[a-z_]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .associate { block ->
                block.groupValues[1] to
                    Regex("""<item quantity="([a-z]+)">([^<]*)</item>""")
                        .findAll(block.groupValues[2])
                        .associate { it.groupValues[1] to it.groupValues[2] }
            }
}

package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.policy.CloseButton.Match
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class CloseButtonFinderTest {
    private val finder = CloseButtonFinder(AdRules.parse(AdRulesTest.BASE, appVersionCode = 2))
    private val topRight = BoundingBox(980f, 40f, 1060f, 120f)
    private val middle = BoundingBox(490f, 1150f, 590f, 1250f)
    private val bottomRight = BoundingBox(760f, 2200f, 1060f, 2320f)

    private fun find(root: UiNode) = finder.find(root, W, H)

    private fun ad(vararg children: UiNode) = node(*children, bounds = BoundingBox(0f, 0f, W.toFloat(), H.toFloat()))

    @Test
    fun `clickable labeled close in the corner is found`() {
        val result = find(ad(node(desc = "Close", clickable = true, bounds = topRight)))
        assertEquals(listOf(CloseButton(topRight, Match.LABEL, result.single().score)), result)
    }

    @Test
    fun `label inside a small clickable container returns the container`() {
        val button = node(node(text = "Skip ad", bounds = BoundingBox(800f, 2230f, 1000f, 2290f)), clickable = true, bounds = bottomRight)
        assertEquals(bottomRight, finder.best(ad(button), W, H)?.bounds)
    }

    @Test
    fun `label with no clickable element is ignored`() {
        assertTrue(find(ad(node(text = "Close", bounds = topRight))).isEmpty())
    }

    @Test
    fun `label whose clickable parent is the whole ad is ignored`() {
        val root = node(node(text = "Close", bounds = topRight), clickable = true, bounds = BoundingBox(0f, 0f, W.toFloat(), H.toFloat()))
        assertTrue(find(root).isEmpty())
    }

    @Test
    fun `corner-near elements rank before central ones`() {
        val result =
            find(
                ad(
                    node(text = "Close", clickable = true, bounds = middle),
                    node(text = "Skip ad", clickable = true, bounds = bottomRight),
                    node(text = "×", clickable = true, bounds = topRight),
                ),
            )
        assertEquals(listOf(topRight, bottomRight, middle), result.map { it.bounds })
    }

    @Test
    fun `smaller element wins at the same corner distance`() {
        val small = BoundingBox(1000f, 20f, 1060f, 80f)
        val large = BoundingBox(880f, -100f, 1180f, 200f)
        val bigButton = node(text = "Close", clickable = true, bounds = large)
        val smallButton = node(text = "Close", clickable = true, bounds = small)
        assertEquals(small, find(ad(bigButton, smallButton)).first().bounds)
    }

    @Test
    fun `view id words match unlabeled buttons, ranked below labels`() {
        val left = BoundingBox(20f, 40f, 100f, 120f)
        val result =
            find(
                ad(
                    node(id = "com.unity3d.ads:id/close_button", clickable = true, bounds = left),
                    node(desc = "Close", clickable = true, bounds = topRight),
                ),
            )
        assertEquals(listOf(Match.LABEL, Match.VIEW_ID), result.map { it.matchedBy })
        assertEquals(left, result[1].bounds)
    }

    @Test
    fun `a button and its label child are reported once`() {
        val button = node(node(text = "Close", bounds = topRight), desc = "Close", clickable = true, bounds = topRight)
        assertEquals(1, find(ad(button)).size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["إغلاق", "CLOSE", "×"])
    fun `labels match in any language and case`(label: String) {
        assertEquals(topRight, finder.best(ad(node(text = label, clickable = true, bounds = topRight)), W, H)?.bounds)
    }

    @Test
    fun `off-screen and empty elements are ignored`() {
        val off = BoundingBox(1200f, 40f, 1280f, 120f)
        val empty = BoundingBox(10f, 10f, 10f, 10f)
        val offButton = node(text = "Close", clickable = true, bounds = off)
        val emptyButton = node(text = "Close", clickable = true, bounds = empty)
        assertTrue(find(ad(offButton, emptyButton)).isEmpty())
    }

    @Test
    fun `other clickable elements are ignored`() {
        assertNull(finder.best(ad(node(text = "Install", clickable = true, bounds = topRight)), W, H))
    }

    @Test
    fun `shipped rules know the admob close description`() {
        val shipped = CloseButtonFinder(AdRulesFixture.shipped())
        val root = ad(node(desc = "Interstitial close button", clickable = true, bounds = topRight))
        assertEquals(topRight, shipped.best(root, W, H)?.bounds)
    }

    @Test
    fun `deep trees do not overflow the stack`() {
        var chain: UiNode = node(text = "Close", clickable = true, bounds = topRight)
        repeat(2_000) { chain = node(chain) }
        assertEquals(topRight, finder.best(chain, W, H)?.bounds)
    }

    @Test
    fun `bad screen size is rejected`() {
        assertThrows<IllegalArgumentException> { finder.find(ad(), 0, H) }
    }

    private companion object {
        const val W = 1080
        const val H = 2400
    }
}

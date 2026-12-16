package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** Phone review item 27: the X search runs on all four corners of a covered ad's frame, in dp. */
class CornerGlyphSearchTest {
    /** Galaxy S942B: 1080 x 2340 screen, density 2.625, captured at 473 x 1024 (decision 0029). */
    private val density = 2.625f
    private val scale = 2340f / 1024f
    private val frame = PixelFrame().apply { reset(473, 1024, screenScale = scale) }
    private val search = CornerGlyphSearch()

    /** A photo-like ad: smooth light and shade, so no corner is plain. */
    private fun photo() {
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val wave = (sin(x / 17f) * cos(y / 23f) + 1f) / 2f
                set(x, y, (50 + wave * 170).roundToInt())
            }
        }
    }

    private fun set(
        x: Int,
        y: Int,
        level: Int,
    ) {
        frame.pixels[y * frame.width + x] = (0xFF shl 24) or (level shl 16) or (level shl 8) or level
    }

    /** A close button as Vungle-like ads draw it: a dark translucent circle with a white X, centred at ([cxDp], [cyDp]). */
    private fun closeButton(
        cxDp: Float,
        cyDp: Float,
    ) {
        val perDp = density / scale
        val cx = cxDp * perDp
        val cy = cyDp * perDp
        val radius = 16 * perDp
        val half = 7 * perDp
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val dx = x - cx
                val dy = y - cy
                if (hypot(dx, dy) > radius) continue
                val level = frame.gray(x, y) * 2 / 5
                val onStroke = abs(dx) <= half && abs(dy) <= half && (abs(dx - dy) <= 1.6f * perDp || abs(dx + dy) <= 1.6f * perDp)
                set(x, y, if (onStroke) 250 else level)
            }
        }
    }

    @Test
    fun `an X on a circle near the top-right corner is found there, and only there`() {
        photo()
        val widthDp = frame.width * scale / density
        closeButton(cxDp = widthDp - 28f, cyDp = 44f)
        val result = search.search(frame, density)
        assertEquals(Corner.entries, result.corners.map { it.corner })
        val topRight = result.corners.single { it.corner == Corner.TOP_RIGHT }
        assertTrue(result.describe(), topRight.found)
        assertTrue(result.corners.filter { it.corner != Corner.TOP_RIGHT }.none { it.found })
        val best = result.best
        assertNotNull(best)
        // The button area holds the X's centre on the screen (1080 - 28 dp, 44 dp) and is about the circle's size.
        val cx = 1080f - 28f * density
        val cy = 44f * density
        assertTrue("$best", best!!.left < cx && cx < best.right && best.top < cy && cy < best.bottom)
        assertTrue("$best", best.width in 20f * density..48f * density)
    }

    @Test
    fun `a plain or photo ad has no X in any corner`() {
        frame.pixels.fill(0xFF202020.toInt())
        val plain = search.search(frame, density)
        assertNull(plain.best)
        assertEquals("tl none - tr none - bl none - br none -", plain.describe())
        photo()
        assertTrue(
            search
                .search(frame, density)
                .corners
                .none { it.found },
        )
    }

    @Test
    fun `the log line names each corner, its score and where a found X is`() {
        val found =
            CornerGlyph(
                Corner.TOP_LEFT,
                com.ghadd.core.policy
                    .XMatch(10, 10, 26, 26, 0.913f, true),
                BoundingBox(10f, 120f, 74f, 184f),
            )
        val miss =
            CornerGlyph(
                Corner.TOP_RIGHT,
                com.ghadd.core.policy
                    .XMatch(0, 0, 9, 9, 0.31f, false),
                null,
            )
        val none = CornerGlyph(Corner.BOTTOM_LEFT, null, null)
        assertEquals(
            "tl found 0.91 (10,120 64x64) tr none 0.31 bl none -",
            GlyphSearch(listOf(found, miss, none)).describe(),
        )
        assertFalse(miss.found)
    }
}

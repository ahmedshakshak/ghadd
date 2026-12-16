package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AnswerSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class OverlayLayoutTest {
    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)

    @Test
    fun `patches grow by the margin and stay on screen`() {
        assertEquals(BoundingBox(80f, 160f, 320f, 640f), OverlayLayout.patchRect(BoundingBox(100f, 200f, 300f, 600f), screen))
        assertEquals(BoundingBox(0f, 0f, 110f, 110f), OverlayLayout.patchRect(BoundingBox(0f, 0f, 100f, 100f), screen))
        assertNull(OverlayLayout.patchRect(BoundingBox(2000f, 0f, 2100f, 100f), screen))
    }

    /** Item 27: the open corners sit at the ad window's corners inside the app area, off the system bars. */
    @Test
    fun `corner peeks sit inside the app area and stay closed where a person is`() {
        // Galaxy S942B, portrait, 3-button navigation: app area 110 to 2214; 56 dp at density 2.625.
        val area = BoundingBox(0f, 110f, 1080f, 2214f)
        val side = 147f
        assertEquals(
            listOf(
                BoundingBox(0f, 110f, 147f, 257f),
                BoundingBox(933f, 110f, 1080f, 257f),
                BoundingBox(0f, 2067f, 147f, 2214f),
                BoundingBox(933f, 2067f, 1080f, 2214f),
            ),
            OverlayLayout.cornerPeeks(area, side, emptyList()),
        )
        // A person's cover touching the top-right square keeps that corner closed; one beside it does not.
        val person = BoundingBox(700f, 200f, 1000f, 900f)
        val beside = BoundingBox(200f, 300f, 600f, 900f)
        assertEquals(
            listOf(BoundingBox(0f, 110f, 147f, 257f), null, BoundingBox(0f, 2067f, 147f, 2214f), BoundingBox(933f, 2067f, 1080f, 2214f)),
            OverlayLayout.cornerPeeks(area, side, listOf(person, beside)),
        )
        // Landscape, buttons on the right: the right squares stop at the navigation bar.
        val landscape = BoundingBox(0f, 110f, 2214f, 1080f)
        assertEquals(BoundingBox(2067f, 110f, 2214f, 257f), OverlayLayout.cornerPeeks(landscape, side, emptyList())[1])
        // A tiny window gets squares of at most half its size.
        assertEquals(BoundingBox(0f, 0f, 50f, 40f), OverlayLayout.cornerPeeks(BoundingBox(0f, 0f, 100f, 80f), side, emptyList())[0])
    }

    /** Item 27: the Close ad button sits at the bottom of the cover, above the navigation bar, off cut-outs and corners. */
    @Test
    fun `the close-ad button sits above the navigation bar and off the open corners and cut-outs`() {
        val area = BoundingBox(0f, 110f, 1080f, 2214f)
        val margin = 63f
        val button = OverlayLayout.exitButtonRect(area, emptyList(), 400f, 150f, margin)
        assertEquals(BoundingBox(340f, 2001f, 740f, 2151f), button)
        // Open corners at the bottom do not reach the centred button.
        val corners = OverlayLayout.cornerPeeks(area, 147f, emptyList()).filterNotNull()
        assertEquals(button, OverlayLayout.exitButtonRect(area, corners, 400f, 150f, margin))
        // A close button cut out at the bottom centre pushes it up, above the cut-out.
        val cutout = BoundingBox(480f, 2050f, 600f, 2170f)
        val moved = OverlayLayout.exitButtonRect(area, corners + cutout, 400f, 150f, margin)!!
        assertTrue("$moved", moved.bottom <= cutout.top && moved.bottom > cutout.top - 2 * margin)
        assertTrue((corners + cutout).none { it.intersection(moved) > 0f })
        // A wide button in a narrow cover would sit on the corners: it moves above them.
        val narrow = BoundingBox(0f, 110f, 400f, 900f)
        val narrowCorners = OverlayLayout.cornerPeeks(narrow, 147f, emptyList()).filterNotNull()
        val placed = OverlayLayout.exitButtonRect(narrow, narrowCorners, 260f, 100f, 20f)!!
        assertTrue(narrowCorners.none { it.intersection(placed) > 0f })
        // No room at all: no button.
        assertNull(OverlayLayout.exitButtonRect(BoundingBox(0f, 0f, 300f, 120f), emptyList(), 400f, 150f, margin))
    }

    /** Item 14: the app area is the screen minus the status bar and the navigation bar. */
    @Test
    fun `the app area leaves out the status bar and the navigation bar`() {
        // Galaxy S942B-like, portrait, 3-button navigation: status bar 0 to 110, buttons from 2214.
        val galaxy = BoundingBox(0f, 0f, 1080f, 2340f)
        assertEquals(BoundingBox(0f, 110f, 1080f, 2214f), OverlayLayout.appArea(galaxy, 0f, 110f, 0f, 126f))
        // Landscape: the 3 buttons move to the right edge.
        val landscape = BoundingBox(0f, 0f, 2340f, 1080f)
        assertEquals(BoundingBox(0f, 110f, 2214f, 1080f), OverlayLayout.appArea(landscape, 0f, 110f, 126f, 0f))
        // Pixel 7 emulator: status bar 136; gesture navigation keeps a 63 px handle area clear.
        assertEquals(BoundingBox(0f, 136f, 1080f, 2337f), OverlayLayout.appArea(screen, 0f, 136f, 0f, 63f))
        // No bars, or insets that leave nothing: the whole screen.
        assertEquals(screen, OverlayLayout.appArea(screen, 0f, 0f, 0f, 0f))
        assertEquals(screen, OverlayLayout.appArea(screen, 0f, 1500f, 0f, 1500f))
    }

    @Test
    fun `small patches still grow by the minimum margin`() {
        assertEquals(BoundingBox(492f, 492f, 548f, 568f), OverlayLayout.patchRect(BoundingBox(500f, 500f, 540f, 560f), screen))
    }

    @Test
    fun `the margin stays inside the captured window`() {
        val chrome = BoundingBox(0f, 136f, 1080f, 2400f)
        assertEquals(BoundingBox(160f, 136f, 640f, 975f), OverlayLayout.patchRect(BoundingBox(200f, 150f, 600f, 900f), chrome))
    }

    @Test
    fun `the cover reaches the photo's edges`() {
        // Emulator 2026-12-16 (bug B): Marie Curie's portrait in Chrome spans x 213 to 869 from
        // y 620. The detector's box started at y 692, and a 6% margin left a 23 px sliver showing.
        val detected = BoundingBox(216f, 692f, 866f, 1520f)
        val cover = OverlayLayout.patchRect(detected, BoundingBox(0f, 136f, 1080f, 2400f))!!
        assertTrue("top ${cover.top}", cover.top <= 620f)
        assertTrue("left ${cover.left}", cover.left <= 213f)
        assertTrue("right ${cover.right}", cover.right >= 869f)
    }

    @Test
    fun `cutouts grow a little around the button`() {
        assertEquals(BoundingBox(968f, 28f, 1072f, 132f), OverlayLayout.cutoutRect(BoundingBox(980f, 40f, 1060f, 120f), screen))
    }

    @Test
    fun `uncovered edges are a band of the shorter side`() {
        val band = 1080f * OverlayLayout.EDGE_BAND
        assertEquals(BoundingBox(band, band, 1080f - band, 2400f - band), OverlayLayout.edgesUncovered(screen))
    }

    @Test
    fun `shift moves both corners`() {
        assertEquals(BoundingBox(110f, 150f, 210f, 250f), OverlayLayout.shifted(BoundingBox(100f, 200f, 200f, 300f), 10f, -50f))
    }

    @Test
    fun `countdown rounds up to whole seconds`() {
        assertEquals(30, OverlayLayout.countdownSeconds(29_001))
        assertEquals(1, OverlayLayout.countdownSeconds(1))
        assertEquals(0, OverlayLayout.countdownSeconds(0))
    }

    @Test
    fun `blur mode blurs, the strict modes cover`() {
        assertEquals(HideStyle.BLUR, HideStyle.forMode(ShieldMode.BLUR))
        assertEquals(HideStyle.COVER, HideStyle.forMode(ShieldMode.SMART_STRICT))
        assertEquals(HideStyle.COVER, HideStyle.forMode(ShieldMode.STRICT_EVERYWHERE))
    }

    @Test
    fun `pixelate averages blocks in frame coordinates`() {
        val frame = PixelFrame()
        // 60x120 frame at half scale: it shows a 120x240 screen area starting at (100, 0).
        frame.reset(60, 120, screenLeft = 100f, screenTop = 0f, screenScale = 2f)
        for (y in 0 until 120) for (x in 0 until 60) frame.pixels[y * 60 + x] = if (y < 60) 0xFF_FF_00_00.toInt() else 0xFF_00_00_FF.toInt()
        val patch = Pixelator.pixelate(frame, BoundingBox(100f, 0f, 220f, 240f))!!
        assertEquals(3, patch.columns)
        assertEquals(6, patch.rows)
        assertEquals(0xFF_FF_00_00.toInt(), patch.pixels[0])
        assertEquals(0xFF_00_00_FF.toInt(), patch.pixels[patch.pixels.size - 1])
    }

    @Test
    fun `pixelate ignores boxes outside the frame`() {
        val frame = PixelFrame()
        frame.reset(10, 10)
        assertNull(Pixelator.pixelate(frame, BoundingBox(50f, 50f, 60f, 60f)))
    }

    @Test
    fun `detection labels show the answer with two decimals in ASCII digits and its source`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("F 0.83 body", DetectionLabel.text(Gender.FEMALE, 0.834f))
            assertEquals("M 0.97 body", DetectionLabel.text(Gender.MALE, 0.97f, AnswerSource.BODY))
            assertEquals("F 0.93 face", DetectionLabel.text(Gender.FEMALE, 0.93f, AnswerSource.FACE))
            assertEquals("M 1.00 face", DetectionLabel.text(Gender.MALE, 1.2f, AnswerSource.FACE))
            assertEquals("?", DetectionLabel.text(Gender.UNKNOWN, 0f))
            assertEquals("? conflict", DetectionLabel.text(Gender.UNKNOWN, 0f, AnswerSource.CONFLICT))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `a scene with only developer marks still draws`() {
        val mark = DetectionMark(BoundingBox(0f, 0f, 10f, 10f), "?", shown = true)
        assertFalse(OverlayScene(HideStyle.COVER, emptyList(), marks = listOf(mark)).isEmpty)
    }
}

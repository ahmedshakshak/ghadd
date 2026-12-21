package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0039, amended 2026-12-21: a person's cover stays inside the picture they are in. */
class PersonClipTest {
    /** Galaxy S26, 1080 x 2340: the status bar ends at 110, the 3 buttons start at 2214. */
    private val clip = BoundingBox(0f, 110f, 1080f, 2214f)

    // Facebook, 2026-12-21 (`1797856827014-166.json`): a close-up selfie video under a 175 px post header.
    private val video = BoundingBox(0f, 290f, 1080f, 1640f)
    private val body = BoundingBox(7f, 290f, 1074f, 2323f)
    private val bodyFace = BoundingBox(180f, 439f, 817f, 1075f)
    private val head = BoundingBox(35f, 290f, 955f, 1072f)
    private val headFace = BoundingBox(169f, 411f, 835f, 1074f)

    @Test
    fun `the facebook body box is clipped to the video, through the caption and buttons no more`() {
        assertTrue(PersonClip.holds(video, body, bodyFace))
        val before = OverlayLayout.patchRect(body, clip)!!
        assertEquals("before: the whole app area", clip, before)
        val cover = PersonClip.cover(body, clip, video, bodyFace)!!
        assertEquals(ClipSource.MEDIA, cover.source)
        assertEquals(video, cover.rect)
        assertEquals(64, (cover.rect.area * 100f / before.area).toInt())
    }

    @Test
    fun `the facebook head box keeps its whole box and loses only the margin over the header`() {
        assertTrue(PersonClip.holds(video, head, headFace))
        val before = OverlayLayout.patchRect(head, clip)!!
        val cover = PersonClip.cover(head, clip, video, headFace)!!
        assertEquals(ClipSource.MEDIA, cover.source)
        assertEquals(BoundingBox(before.left, video.top, before.right, before.bottom), cover.rect)
        assertTrue("the box itself stays covered", inside(head, cover.rect))
    }

    @Test
    fun `a person inside a photo keeps the cover, cut only where the margin leaves the photo`() {
        val photo = BoundingBox(40f, 600f, 1040f, 1600f)
        val person = BoundingBox(300f, 700f, 600f, 1500f)
        assertTrue(PersonClip.holds(photo, person, null))
        val cover = PersonClip.cover(person, clip, photo, null)!!
        assertEquals(BoundingBox(270f, 620f, 630f, 1580f), cover.rect)
        assertEquals("the margin fits inside the photo: nothing to clip", ClipSource.NONE, cover.source)

        val touching = BoundingBox(300f, 600f, 600f, 1400f)
        val cut = PersonClip.cover(touching, clip, photo, null)!!
        assertEquals(ClipSource.MEDIA, cut.source)
        assertEquals("no margin above the photo's top", 600f, cut.rect.top)
        assertEquals(1480f, cut.rect.bottom)
    }

    @Test
    fun `with no media view a face limits how far below and beside it a cover reaches`() {
        val face = BoundingBox(500f, 300f, 560f, 360f)
        // The detector carried this box 20 face heights below the face.
        val person = BoundingBox(400f, 280f, 700f, 1560f)
        val cover = PersonClip.cover(person, clip, null, face)!!
        assertEquals(ClipSource.FACE, cover.source)
        assertEquals(360f + 13 * 60f, cover.rect.bottom)
        assertEquals(OverlayLayout.patchRect(person, clip)!!.top, cover.rect.top)

        val wide = BoundingBox(0f, 280f, 1080f, 900f)
        val sides = PersonClip.cover(wide, clip, null, face)!!
        assertEquals(500f - 4.5f * 60f, sides.rect.left)
        assertEquals(560f + 4.5f * 60f, sides.rect.right)
    }

    @Test
    fun `a standing person seen with a usable face is not cut by the face limit`() {
        // Instagram, 2026-12-18 report (#574): 60 px face, feet 11.5 face heights below it.
        val face = BoundingBox(170f, 500f, 230f, 559f)
        val person = BoundingBox(30f, 470f, 379f, 1234f)
        val cover = PersonClip.cover(person, clip, null, face)!!
        assertEquals(ClipSource.NONE, cover.source)
        assertEquals(OverlayLayout.patchRect(person, clip), cover.rect)
    }

    @Test
    fun `with no face and no media view the cover is unchanged`() {
        val cover = PersonClip.cover(body, clip, null, null)!!
        assertEquals(ClipSource.NONE, cover.source)
        assertEquals(OverlayLayout.patchRect(body, clip), cover.rect)
    }

    @Test
    fun `a cover is never smaller than the face box plus its margin`() {
        // A media view that holds the box and most of the face, but cuts the face's margin.
        val face = BoundingBox(300f, 280f, 500f, 480f)
        val person = BoundingBox(200f, 260f, 600f, 1000f)
        val media = BoundingBox(150f, 300f, 700f, 1100f)
        assertTrue(PersonClip.holds(media, person, face))
        val cover = PersonClip.cover(person, clip, media, face)!!
        val faceCover = OverlayLayout.patchRect(face, clip)!!
        assertTrue(inside(faceCover, cover.rect))
        assertEquals(faceCover.top, cover.rect.top)
        assertTrue(inside(cover.rect, OverlayLayout.patchRect(person, clip)!!))
    }

    @Test
    fun `a limit that misses the cover leaves it whole`() {
        val elsewhere = BoundingBox(0f, 1800f, 200f, 2000f)
        val person = BoundingBox(300f, 400f, 600f, 900f)
        val cover = PersonClip.cover(person, clip, elsewhere, null)!!
        assertEquals(ClipSource.NONE, cover.source)
        assertEquals(OverlayLayout.patchRect(person, clip), cover.rect)
    }

    @Test
    fun `a view must hold most of the box and the face to limit the cover`() {
        val person = BoundingBox(100f, 300f, 500f, 1300f)
        assertFalse("a play icon", PersonClip.holds(BoundingBox(250f, 600f, 350f, 700f), person, null))
        assertFalse("under half the box", PersonClip.holds(BoundingBox(0f, 300f, 1080f, 750f), person, null))
        assertTrue(PersonClip.holds(BoundingBox(0f, 300f, 1080f, 900f), person, null))
        assertFalse(
            "the face is outside it",
            PersonClip.holds(BoundingBox(0f, 500f, 1080f, 1400f), person, BoundingBox(250f, 320f, 350f, 420f)),
        )
    }

    @Test
    fun `media views are known by class or description, never by size alone`() {
        assertTrue(PersonClip.isMediaView("android.view.TextureView", null))
        assertTrue(PersonClip.isMediaView("android.widget.Image", null))
        assertTrue(PersonClip.isMediaView("android.view.ViewGroup", "May be an image of 1 person"))
        assertTrue(PersonClip.isMediaView("android.widget.FrameLayout", "Video, 0:12"))
        assertTrue(PersonClip.isMediaView("android.view.View", "صورة"))
        assertFalse(PersonClip.isMediaView("android.view.ViewGroup", null))
        assertFalse(PersonClip.isMediaView("android.widget.TextView", "Like"))
    }

    @Test
    fun `a stretched cover stretches its limit by the same distances`() {
        val from = BoundingBox(100f, 500f, 400f, 900f)
        val to = BoundingBox(100f, 380f, 400f, 960f)
        assertEquals(BoundingBox(0f, 280f, 1080f, 1060f), PersonClip.followed(BoundingBox(0f, 400f, 1080f, 1000f), from, to))
        assertNull(PersonClip.followed(null, from, to))
    }

    @Test
    fun `sides on the edge of the list or window are open, inner sides stay`() {
        val list = BoundingBox(0f, 285f, 1080f, 2274f)
        val entering = PersonClip.uncut(BoundingBox(141f, 1792f, 939f, 2274f), list)
        assertEquals(141f, entering.left)
        assertEquals(1792f, entering.top)
        assertEquals(939f, entering.right)
        assertTrue("cut by the list's bottom", entering.bottom > 10_000f)
        val inside = BoundingBox(141f, 989f, 939f, 2073f)
        assertEquals(inside, PersonClip.uncut(inside, list))
        // The photo then moves up 600 px with the content: the person below its old edge stays covered.
        val person = BoundingBox(300f, 1192f, 700f, 2200f)
        val cover = PersonClip.cover(person, list, OverlayLayout.shifted(entering, 0f, -600f), null)!!
        assertEquals(OverlayLayout.patchRect(person, list)!!.bottom, cover.rect.bottom)
    }

    @Test
    fun `while the content moves the photo keeps the cover's margin`() {
        val still = PersonClip.cover(body, clip, video, bodyFace)!!
        assertEquals(video.bottom, still.rect.bottom)
        val moving = PersonClip.cover(body, clip, video, bodyFace, moving = true)!!
        assertEquals(video.bottom + body.height * OverlayLayout.PATCH_MARGIN, moving.rect.bottom)
        assertEquals(ClipSource.MEDIA, moving.source)
    }

    private fun inside(
        inner: BoundingBox,
        outer: BoundingBox,
    ) = inner.left >= outer.left && inner.top >= outer.top && inner.right <= outer.right && inner.bottom <= outer.bottom
}

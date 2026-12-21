package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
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

    // 2026-12-21 tuning. Facebook, 13:38 (`1797860283170-427.json`): one box from a man's video at the top,
    // through the post header, into a photo post below. Bounds of the views read off the screenshot.
    private val list = BoundingBox(0f, 115f, 1080f, 2214f)
    private val topVideo = PersonClip.uncut(BoundingBox(0f, 115f, 1080f, 695f), list)
    private val photoPost = PersonClip.uncut(BoundingBox(0f, 1165f, 1080f, 2214f), list)
    private val twoPosts = BoundingBox(7f, 129f, 1075f, 2246f)
    private val manFace = BoundingBox(216f, 142f, 676f, 603f)
    private val s26 = BoundingBox(0f, 0f, 1080f, 2340f)

    @Test
    fun `rule 2 - the 13 38 box at 0_31 is giant and weak, and spread over two pictures gets no cover`() {
        assertTrue(GiantBoxes.isGiantWeak(Detection(twoPosts, 0.31f), s26))
        assertFalse("a strong score is not weak", GiantBoxes.isGiantWeak(Detection(twoPosts, 0.6f), s26))
        val parts = PersonClip.parts(twoPosts, listOf(topVideo, photoPost), null)
        val none = PersonClip.cover(twoPosts, clip, null, null, parts = parts, giantWeak = true)!!
        assertEquals(ClipSource.SKIPPED, none.source)
        assertTrue(none.rects.isEmpty())
        // A known face keeps its own cover.
        val withFace = PersonClip.cover(twoPosts, clip, null, manFace, parts = parts, giantWeak = true)!!
        assertEquals(listOf(OverlayLayout.patchRect(manFace, clip)), withFace.rects)
    }

    @Test
    fun `rule 2 - a giant weak box inside one photo is kept and clipped to the photo`() {
        // Instagram, S26 2026-12-21 (#206): a woman's close-up, 0.326, under the photo's caption bar.
        val closeUp = BoundingBox(7f, 506f, 1074f, 2328f)
        assertTrue(GiantBoxes.isGiantWeak(Detection(closeUp, 0.326f), s26))
        val photo = PersonClip.uncut(BoundingBox(0f, 500f, 1080f, 2214f), list)
        assertTrue(PersonClip.parts(closeUp, listOf(photo), null).isEmpty())
        val cover = PersonClip.cover(closeUp, clip, photo, null, giantWeak = true)!!
        assertEquals(ClipSource.MEDIA, cover.source)
        assertEquals(BoundingBox(0f, 500f, 1080f, 2214f), cover.rect)
    }

    @Test
    fun `rule 2 - a real close-up over 60 percent of the screen with a score of 0_8 is kept`() {
        assertTrue(body.area > s26.area * GiantBoxes.MIN_SCREEN_SHARE)
        assertFalse(GiantBoxes.isGiantWeak(Detection(body, 0.8f), s26))
        assertFalse("a small weak box is kept", GiantBoxes.isGiantWeak(Detection(head, 0.29f), s26))
    }

    @Test
    fun `rule 1 - the 13 38 box at 0_6 is cut into the video and the photo, the header between them shows`() {
        val avatar = BoundingBox(30f, 1010f, 130f, 1110f)
        val parts = PersonClip.parts(twoPosts, listOf(topVideo, avatar, photoPost), manFace)
        assertEquals("the avatar holds too little of the box", listOf(photoPost, topVideo), parts)
        val cover = PersonClip.cover(twoPosts, clip, null, manFace, parts = parts)!!
        assertEquals(ClipSource.SPLIT, cover.source)
        assertEquals(listOf(BoundingBox(0f, 1165f, 1080f, 2214f), BoundingBox(0f, 110f, 1080f, 695f)), cover.rects)
        val before = OverlayLayout.patchRect(twoPosts, clip)!!
        assertEquals("the whole app area before", clip, before)
        assertEquals(77, (cover.area * 100f / before.area).toInt())
    }

    @Test
    fun `rule 1 - a box over two photos gets one cover on each`() {
        val upper = BoundingBox(40f, 300f, 1040f, 1100f)
        val lower = BoundingBox(40f, 1300f, 1040f, 2100f)
        val person = BoundingBox(200f, 700f, 800f, 1700f)
        val parts = PersonClip.parts(person, listOf(upper, lower), null)
        assertEquals(2, parts.size)
        val cover = PersonClip.cover(person, clip, null, null, parts = parts)!!
        assertEquals(ClipSource.SPLIT, cover.source)
        val full = OverlayLayout.patchRect(person, clip)!!
        assertEquals(
            setOf(BoundingBox(full.left, full.top, full.right, 1100f), BoundingBox(full.left, 1300f, full.right, full.bottom)),
            cover.rects.toSet(),
        )
    }

    @Test
    fun `rule 1 - a box over a photo and plain text is not split, and is clipped as before`() {
        val photo = BoundingBox(40f, 300f, 1040f, 1300f)
        val person = BoundingBox(200f, 400f, 800f, 1700f)
        assertTrue(PersonClip.parts(person, listOf(photo), null).isEmpty())
        val cover = PersonClip.cover(person, clip, photo, null, parts = PersonClip.parts(person, listOf(photo), null))!!
        assertEquals(ClipSource.MEDIA, cover.source)
        assertEquals(1300f, cover.rect.bottom)
        assertEquals(1, cover.rects.size)
    }

    @Test
    fun `rule 1 - nested views are one picture, and a face on no picture keeps its own cover`() {
        val post = BoundingBox(0f, 300f, 1080f, 1100f)
        val inner = BoundingBox(40f, 320f, 1040f, 1080f)
        val person = BoundingBox(200f, 500f, 800f, 1300f)
        assertTrue("one picture inside another", PersonClip.parts(person, listOf(post, inner), null).isEmpty())

        val upper = BoundingBox(40f, 300f, 1040f, 900f)
        val lower = BoundingBox(40f, 1300f, 1040f, 2100f)
        val tall = BoundingBox(200f, 500f, 800f, 1900f)
        val face = BoundingBox(400f, 1000f, 500f, 1100f)
        val parts = PersonClip.parts(tall, listOf(upper, lower), face)
        assertEquals(2, parts.size)
        val cover = PersonClip.cover(tall, clip, null, face, parts = parts)!!
        assertEquals("one per picture, and the face", 3, cover.rects.size)
        assertTrue(cover.rects.contains(OverlayLayout.patchRect(face, clip)))
    }

    @Test
    fun `rule 1 - the face's picture is a part however little of the box it holds`() {
        val video = BoundingBox(0f, 200f, 1080f, 500f)
        val photo = BoundingBox(0f, 700f, 1080f, 2100f)
        val person = BoundingBox(100f, 380f, 900f, 2000f)
        val face = BoundingBox(400f, 390f, 480f, 470f)
        assertTrue(video.intersection(person) < person.area * PersonClip.PART_MIN_BOX)
        assertTrue(PersonClip.parts(person, listOf(video, photo), null).isEmpty())
        assertEquals(listOf(photo, video), PersonClip.parts(person, listOf(video, photo), face))
    }

    @Test
    fun `rule 3 - scrolling up, the bottom is the trailing edge and ends at the photo`() {
        val photo = BoundingBox(40f, 600f, 1040f, 1600f)
        val person = BoundingBox(300f, 600f, 600f, 1600f)
        val up = PersonClip.cover(person, clip, photo, null, moving = true, direction = MoveDirection(0, -1))!!
        val margin = person.height * OverlayLayout.PATCH_MARGIN
        assertEquals("the leading edge keeps the margin", photo.top - margin, up.rect.top)
        assertEquals("the trailing edge ends at the photo", photo.bottom, up.rect.bottom)
        assertTrue(up.trimmed)

        val noPhoto = PersonClip.cover(person, clip, null, null, moving = true, direction = MoveDirection(0, -1))!!
        assertEquals("no photo: the box's own edge", person.bottom, noPhoto.rect.bottom)
        assertEquals(person.top - margin, noPhoto.rect.top)
    }

    @Test
    fun `rule 3 - scrolling down, the top is the trailing edge`() {
        val photo = BoundingBox(40f, 600f, 1040f, 1600f)
        val person = BoundingBox(300f, 600f, 600f, 1600f)
        val margin = person.height * OverlayLayout.PATCH_MARGIN
        val down = PersonClip.cover(person, clip, photo, null, moving = true, direction = MoveDirection(0, 1))!!
        assertEquals(photo.top, down.rect.top)
        assertEquals(photo.bottom + margin, down.rect.bottom)
        val noPhoto = PersonClip.cover(person, clip, null, null, moving = true, direction = MoveDirection(0, 1))!!
        assertEquals(person.top, noPhoto.rect.top)
        assertEquals(person.bottom + margin, noPhoto.rect.bottom)
        // Split parts lose the margin on their trailing edge too.
        val parts = PersonClip.parts(twoPosts, listOf(topVideo, photoPost), manFace)
        val split = PersonClip.cover(twoPosts, clip, null, manFace, moving = true, direction = MoveDirection(0, 1), parts = parts)!!
        assertEquals(setOf(110f, 1165f), split.rects.map { it.top }.toSet())
    }

    @Test
    fun `rule 3 - with no measured direction the margins stay on every side`() {
        val photo = BoundingBox(40f, 600f, 1040f, 1600f)
        val person = BoundingBox(300f, 600f, 600f, 1600f)
        val margin = person.height * OverlayLayout.PATCH_MARGIN
        val unknown = PersonClip.cover(person, clip, photo, null, moving = true)!!
        assertEquals(photo.top - margin, unknown.rect.top)
        assertEquals(photo.bottom + margin, unknown.rect.bottom)
        assertFalse(unknown.trimmed)
        val noPhoto = PersonClip.cover(person, clip, null, null, moving = true)!!
        assertEquals(OverlayLayout.patchRect(person, clip), noPhoto.rect)
        assertEquals(
            "a still screen ignores the direction",
            PersonClip.cover(person, clip, photo, null)!!.rect,
            PersonClip.cover(person, clip, photo, null, direction = MoveDirection(0, -1))!!.rect,
        )
    }

    private fun inside(
        inner: BoundingBox,
        outer: BoundingBox,
    ) = inner.left >= outer.left && inner.top >= outer.top && inner.right <= outer.right && inner.bottom <= outer.bottom
}

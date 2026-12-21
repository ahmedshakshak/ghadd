package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone review item 16: covers follow the views of a scrolling feed. */
class ViewAnchorsTest {
    private object Handle : ViewAnchor

    private val window = BoundingBox(0f, 0f, 1080f, 2400f)

    /** A Facebook-like feed: a list below a top bar, posts with a photo each. */
    private class View(
        val bounds: BoundingBox,
        val className: String? = "android.view.ViewGroup",
        val scrollable: Boolean = false,
        val visible: Boolean = true,
        val children: List<View> = emptyList(),
        val description: String? = null,
    )

    private object Tree : AnchorTree<View> {
        var reads = 0

        override fun childCount(node: View) = node.children.size

        override fun child(
            node: View,
            index: Int,
        ): View = node.children[index].also { reads++ }

        override fun bounds(node: View) = node.bounds

        override fun isVisible(node: View) = node.visible

        override fun isScrollable(node: View) = node.scrollable

        override fun className(node: View) = node.className

        override fun description(node: View) = node.description
    }

    @Test
    fun `a view in the middle of the list moves with both sides`() {
        val a = Anchored(Handle, BoundingBox(0f, 800f, 1080f, 1880f))
        assertTrue(a.follow(BoundingBox(0f, 650f, 1080f, 1730f), maxJump = 1_200f))
        assertEquals(-150f, a.dy)
        assertEquals(0f, a.dx)
        assertNull("not cut", a.clip())
    }

    @Test
    fun `a view leaving at the top moves with its bottom and is cut at the top`() {
        // The list starts at y 200; the photo's top is stuck there while its bottom moves up.
        val a = Anchored(Handle, BoundingBox(0f, 200f, 1080f, 900f))
        assertTrue(a.follow(BoundingBox(0f, 200f, 1080f, 700f), maxJump = 1_200f))
        assertEquals(-200f, a.dy)
        val clip = a.clip()!!
        assertEquals(200f, clip.top)
        assertTrue(clip.bottom > 2_400f)
    }

    @Test
    fun `a view entering at the bottom moves with its top and is cut at the bottom`() {
        val a = Anchored(Handle, BoundingBox(0f, 2000f, 1080f, 2200f))
        assertTrue(a.follow(BoundingBox(0f, 1700f, 1080f, 2200f), maxJump = 1_200f))
        assertEquals(-300f, a.dy)
        assertEquals(2200f, a.clip()!!.bottom)
        // Its bottom comes into view at 2100: that side still moved less, and the clip sits on it.
        assertTrue(a.follow(BoundingBox(0f, 1500f, 1080f, 2100f), maxJump = 1_200f))
        assertEquals(-200f, a.dy)
        assertEquals(2100f, a.clip()!!.bottom)
        // Fully in view: both sides move together, the cut is gone.
        assertTrue(a.follow(BoundingBox(0f, 1400f, 1080f, 2000f), maxJump = 1_200f))
        assertNull(a.clip())
    }

    @Test
    fun `a jump too big for one step is a reused view`() {
        val a = Anchored(Handle, BoundingBox(0f, 300f, 1080f, 900f))
        assertFalse(a.follow(BoundingBox(0f, 1900f, 1080f, 2300f), maxJump = 1_200f))
        assertEquals("the old bounds stay", 300f, a.bounds.top)
    }

    @Test
    fun `media class names and the size rule`() {
        assertTrue(AnchorRules.isMedia("android.widget.ImageView"))
        assertTrue(AnchorRules.isMedia("android.widget.Image"))
        assertTrue(AnchorRules.isMedia("android.widget.VideoView"))
        assertTrue(AnchorRules.isMedia("android.view.TextureView"))
        assertFalse(AnchorRules.isMedia("android.widget.TextView"))
        assertFalse(AnchorRules.isMedia(null))
        val person = BoundingBox(100f, 500f, 500f, 1200f)
        assertTrue(AnchorRules.canHold(BoundingBox(0f, 400f, 1080f, 1300f), person, window))
        assertFalse("too little of the person", AnchorRules.canHold(BoundingBox(0f, 900f, 1080f, 1300f), person, window))
        assertFalse("the whole window does not move", AnchorRules.canHold(window, person, window))
    }

    @Test
    fun `median of the measured moves`() {
        assertEquals(-120f, AnchorRules.median(floatArrayOf(-100f, -130f, -120f), 3))
        assertEquals(-110f, AnchorRules.median(floatArrayOf(-100f, -120f, 99f), 2))
    }

    @Test
    fun `the smallest photo or list item holding the person is found, away from other subtrees`() {
        val photo = View(BoundingBox(0f, 500f, 1080f, 1500f), "android.widget.ImageView")
        val caption = View(BoundingBox(0f, 1500f, 1080f, 1600f), "android.widget.TextView")
        val post = View(BoundingBox(0f, 400f, 1080f, 1650f), children = listOf(photo, caption))
        val farPhoto = View(BoundingBox(0f, 1700f, 1080f, 2300f), "android.widget.ImageView")
        val far = View(BoundingBox(0f, 1650f, 1080f, 2400f), children = listOf(farPhoto))
        val list =
            View(BoundingBox(0f, 200f, 1080f, 2400f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(post, far))
        val topBar = View(BoundingBox(0f, 0f, 1080f, 200f), children = listOf(View(BoundingBox(0f, 0f, 200f, 200f))))
        val root = View(window, children = listOf(topBar, list))
        val person = BoundingBox(200f, 600f, 700f, 1450f)
        val inPost = BoundingBox(100f, 1450f, 300f, 1640f)

        Tree.reads = 0
        val found = AnchorFinder.find(root, Tree, listOf(person, inPost), window)
        assertSame(photo, found[0].node)
        assertEquals(photo.bounds, found[0].bounds)
        assertSame("a list item holds what no photo holds", post, found[1].node)
        // The top bar's and the far post's children are never read.
        assertEquals(6, Tree.reads)
    }

    @Test
    fun `nothing is found in a custom-drawn screen or when the views are hidden, and the log says why`() {
        val canvas = View(window, "android.view.View", children = listOf(View(BoundingBox(0f, 0f, 1080f, 2000f), "android.view.View")))
        val person = BoundingBox(200f, 600f, 700f, 1450f)
        val drawn = AnchorFinder.find(canvas, Tree, listOf(person), window).single()
        assertNull(drawn.node)
        assertEquals("a view holds it, but nothing scrolls it", AnchorMiss.FIXED_ONLY, drawn.miss)
        assertEquals("android.view.View 83%", drawn.detail)
        val hidden = View(window, children = listOf(View(BoundingBox(0f, 500f, 1080f, 1500f), "android.widget.ImageView", visible = false)))
        assertEquals(AnchorMiss.NO_HOLDER, AnchorFinder.find(hidden, Tree, listOf(person), window).single().miss)
    }

    @Test
    fun `the walk stops at its node budget`() {
        val deep =
            (0 until 50).fold(View(BoundingBox(0f, 500f, 1080f, 1500f), "android.widget.ImageView")) { inner, _ ->
                View(window, children = listOf(inner))
            }
        val found = AnchorFinder.find(deep, Tree, listOf(BoundingBox(200f, 600f, 700f, 1450f)), window, maxNodes = 20).single()
        assertNull(found.node)
        assertEquals(AnchorMiss.BUDGET, found.miss)
    }

    /** Item 24: Facebook-like posts are nested views with no image class; any of them moves with the feed. */
    @Test
    fun `the smallest view inside the scrolling list holds the cover, whatever its class`() {
        val media = View(BoundingBox(0f, 700f, 1080f, 1700f), "com.facebook.litho.ComponentHost")
        val body = View(BoundingBox(0f, 600f, 1080f, 1900f), "android.view.ViewGroup", children = listOf(media))
        val post = View(BoundingBox(0f, 500f, 1080f, 2000f), "android.widget.FrameLayout", children = listOf(body))
        val list = View(BoundingBox(0f, 200f, 1080f, 2300f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(post))
        val root = View(window, children = listOf(list))
        val found = AnchorFinder.find(root, Tree, listOf(BoundingBox(200f, 800f, 700f, 1600f)), window).single()
        assertSame("deep inside the list, not only its direct child", media, found.node)
    }

    /** Item 24: a list that sends scroll events but is not marked scrollable still moves its content. */
    @Test
    fun `a view that sent scroll events counts as scrolling`() {
        val row = View(BoundingBox(0f, 500f, 1080f, 1700f), "android.view.ViewGroup")
        val feed = View(BoundingBox(0f, 200f, 1080f, 2300f), "android.view.ViewGroup", scrollable = false, children = listOf(row))
        val root = View(window, children = listOf(feed))
        val person = BoundingBox(200f, 800f, 700f, 1600f)
        assertEquals(AnchorMiss.FIXED_ONLY, AnchorFinder.find(root, Tree, listOf(person), window).single().miss)
        val found = AnchorFinder.find(root, Tree, listOf(person), window, scrollers = listOf(BoundingBox(0f, 200f, 1080f, 2300f))).single()
        assertSame(row, found.node)
    }

    /** Item 24: the scrolling view's bounds stay while its content moves, so it never carries a cover. */
    @Test
    fun `the scrolling view itself is never the anchor`() {
        val web = View(BoundingBox(0f, 136f, 1080f, 1986f), "android.webkit.WebView", scrollable = true)
        val root = View(window, children = listOf(web))
        val found = AnchorFinder.find(root, Tree, listOf(BoundingBox(200f, 600f, 700f, 1450f)), window).single()
        assertNull(found.node)
        assertEquals(AnchorMiss.FIXED_ONLY, found.miss)
        assertEquals("android.webkit.WebView 77% scrolls", found.detail)
    }

    /**
     * Decision 0039, amended 2026-12-21: Facebook, a close-up selfie video under its post header. The
     * detector carried one box through the caption and buttons; the walk finds the video it is in.
     */
    @Test
    fun `the same walk finds the video each person is in, not the play icon or the post`() {
        val s26 = BoundingBox(0f, 0f, 1080f, 2340f)
        val texture = View(BoundingBox(0f, 290f, 1080f, 1640f), "android.view.TextureView")
        val play = View(BoundingBox(490f, 915f, 590f, 1015f), "android.widget.ImageView")
        val player =
            View(BoundingBox(0f, 290f, 1080f, 1640f), "android.widget.FrameLayout", children = listOf(texture, play), description = "Video")
        val header =
            View(
                BoundingBox(0f, 115f, 1080f, 290f),
                children = listOf(View(BoundingBox(150f, 150f, 700f, 200f), "android.widget.TextView")),
            )
        val caption = View(BoundingBox(0f, 1640f, 1080f, 1800f), "android.widget.TextView")
        val buttons = View(BoundingBox(0f, 1800f, 1080f, 1950f))
        val post = View(BoundingBox(0f, 115f, 1080f, 1950f), children = listOf(header, player, caption, buttons))
        val list = View(BoundingBox(0f, 115f, 1080f, 2214f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(post))
        val root = View(s26, children = listOf(list))
        val body = BoundingBox(7f, 290f, 1074f, 2323f)
        val head = BoundingBox(35f, 290f, 955f, 1072f)
        val faces = listOf(BoundingBox(180f, 439f, 817f, 1075f), BoundingBox(169f, 411f, 835f, 1074f))

        val found = AnchorFinder.find(root, Tree, listOf(body, head), s26, faces = faces)
        assertSame("the first of two views of one size", player, found[0].media)
        assertEquals("the list's sides may cut it, its top and bottom do not", 290f, found[0].mediaBounds!!.top)
        assertEquals(1640f, found[0].mediaBounds!!.bottom)
        assertTrue(found[0].mediaBounds!!.left < -1_000f && found[0].mediaBounds!!.right > 10_000f)
        assertEquals(list.bounds, found[0].mediaViewport)
        assertSame(player, found[1].media)
        assertSame("the cover follows the video too", player, found[0].node)
    }

    /**
     * 2026-12-21 tuning, rule 1: Facebook at 13:38. One box ran from a man's video, through the next
     * post's header, into its photo. The same walk finds both pictures, not the header's avatar.
     */
    @Test
    fun `the same walk finds the pictures of two posts one box spans`() {
        val s26 = BoundingBox(0f, 0f, 1080f, 2340f)
        val video = View(BoundingBox(0f, 115f, 1080f, 695f), "android.view.TextureView")
        val first = View(BoundingBox(0f, 115f, 1080f, 900f), children = listOf(video))
        val avatar = View(BoundingBox(30f, 1010f, 130f, 1110f), "android.widget.ImageView")
        val photo = View(BoundingBox(0f, 1165f, 1080f, 2214f), "android.widget.ImageView")
        val second = View(BoundingBox(0f, 900f, 1080f, 2214f), children = listOf(avatar, photo))
        val list =
            View(BoundingBox(0f, 115f, 1080f, 2214f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(first, second))
        val root = View(s26, children = listOf(list))
        val box = BoundingBox(7f, 129f, 1075f, 2246f)
        val face = BoundingBox(216f, 142f, 676f, 603f)
        val found = AnchorFinder.find(root, Tree, listOf(box), s26, faces = listOf(face)).single()
        assertEquals("no single picture holds half the box and the face", null, found.media)
        assertEquals(listOf(photo, video), found.parts.map { it.node })
        assertEquals(1165f, found.parts[0].bounds.top)
        assertTrue("cut by the list's bottom", found.parts[0].bounds.bottom > 10_000f)
        assertEquals(695f, found.parts[1].bounds.bottom)
        assertEquals(list.bounds, found.parts[1].viewport)
    }

    @Test
    fun `a box on one picture and text gets no parts`() {
        val photo = View(BoundingBox(0f, 300f, 1080f, 1300f), "android.widget.ImageView")
        val text = View(BoundingBox(0f, 1300f, 1080f, 2000f), "android.widget.TextView")
        val list =
            View(BoundingBox(0f, 200f, 1080f, 2400f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(photo, text))
        val found =
            AnchorFinder
                .find(
                    View(window, children = listOf(list)),
                    Tree,
                    listOf(BoundingBox(200f, 400f, 800f, 1700f)),
                    window,
                ).single()
        assertSame(photo, found.media)
        assertTrue(found.parts.isEmpty())
    }

    @Test
    fun `a description marks a drawn photo, and a view without one is no media view`() {
        val drawn = View(BoundingBox(0f, 500f, 1080f, 1500f), "android.view.ViewGroup", description = "May be an image of 1 person")
        val plain = View(BoundingBox(0f, 450f, 1080f, 1550f), "android.view.ViewGroup", children = listOf(drawn))
        val list = View(BoundingBox(0f, 200f, 1080f, 2400f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(plain))
        val root = View(window, children = listOf(list))
        val person = BoundingBox(200f, 600f, 700f, 1450f)
        assertSame(drawn, AnchorFinder.find(root, Tree, listOf(person), window).single().media)

        val bare =
            View(
                BoundingBox(0f, 200f, 1080f, 2400f),
                "androidx.recyclerview.widget.RecyclerView",
                true,
                children = listOf(View(drawn.bounds)),
            )
        assertNull(AnchorFinder.find(View(window, children = listOf(bare)), Tree, listOf(person), window).single().media)
    }

    /** A photo entering at the bottom of the list ends at the list's edge on screen, but goes on behind it. */
    @Test
    fun `a side of a photo that its list cuts limits nothing`() {
        val photo = View(BoundingBox(100f, 1700f, 980f, 2300f), "android.widget.ImageView")
        val list = View(BoundingBox(0f, 200f, 1080f, 2300f), "androidx.recyclerview.widget.RecyclerView", true, children = listOf(photo))
        val root = View(window, children = listOf(list))
        val found = AnchorFinder.find(root, Tree, listOf(BoundingBox(300f, 1750f, 700f, 2300f)), window).single()
        assertSame(photo, found.media)
        val limit = found.mediaBounds!!
        assertEquals(BoundingBox(100f, 1700f, 980f, limit.bottom), limit)
        assertTrue("open below the list's edge", limit.bottom > 10_000f)
    }

    @Test
    fun `a photo that does not hold the face is not the person's picture`() {
        // A banner photo below the face holds most of a long box, but not the face.
        val banner = View(BoundingBox(0f, 700f, 1080f, 1600f), "android.widget.ImageView")
        val root = View(window, children = listOf(View(BoundingBox(0f, 200f, 1080f, 2400f), scrollable = true, children = listOf(banner))))
        val person = BoundingBox(200f, 500f, 700f, 1500f)
        val face = BoundingBox(350f, 520f, 470f, 640f)
        assertNull(AnchorFinder.find(root, Tree, listOf(person), window, faces = listOf(face)).single().media)
        assertSame(
            "without a face, most of the box is enough",
            banner,
            AnchorFinder.find(root, Tree, listOf(person), window).single().media,
        )
    }

    @Test
    fun `bands grow at the leading edge and a check clears what its capture saw`() {
        val list = BoundingBox(0f, 200f, 1080f, 2200f)
        val bands = EnteringBands()
        // Content moves up 300 px: 300 px of new content at the bottom.
        bands.add(list, 0f, -300f)
        assertEquals(listOf(BoundingBox(0f, 1900f, 1080f, 2200f)), bands.rects())
        bands.onCaptureStarted()
        // 120 px more while the capture is checked.
        bands.add(list, 0f, -120f)
        assertEquals(1780f, bands.rects().single().top)
        bands.onChecked()
        assertEquals("only what entered after the capture started", 2080f, bands.rects().single().top)
        // Scrolling stops; the next check clears the rest.
        bands.onCaptureStarted()
        bands.onChecked()
        assertTrue(bands.rects().isEmpty())
        assertNull(bands.region)
    }

    @Test
    fun `reversing shrinks the far band and grows the near one`() {
        val list = BoundingBox(0f, 200f, 1080f, 2200f)
        val bands = EnteringBands()
        bands.add(list, 0f, -300f)
        bands.add(list, 0f, 100f)
        val rects = bands.rects()
        assertEquals(BoundingBox(0f, 200f, 1080f, 300f), rects[0])
        assertEquals(BoundingBox(0f, 2000f, 1080f, 2200f), rects[1])
        // A band never grows past the view.
        bands.add(list, 0f, -5_000f)
        assertEquals(list, bands.rects().single())
    }

    @Test
    fun `an unknown distance veils a fixed band at both ends of the long side`() {
        val list = BoundingBox(0f, 200f, 1080f, 2200f)
        val bands = EnteringBands()
        bands.addFixed(list, 0.25f)
        assertEquals(listOf(BoundingBox(0f, 200f, 1080f, 700f), BoundingBox(0f, 1700f, 1080f, 2200f)), bands.rects())
        val carousel = BoundingBox(0f, 800f, 1080f, 1200f)
        bands.addFixed(carousel, 0.25f)
        assertEquals("another view replaces the bands", 2, bands.rects().size)
        assertEquals(270f, bands.rects()[0].right)
    }
}

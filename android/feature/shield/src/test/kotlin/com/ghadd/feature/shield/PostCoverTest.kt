package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0049: a Sponsored post's cover follows the post's view inside its list. */
class PostCoverTest {
    private val list = BoundingBox(0f, 200f, 1080f, 2400f)
    private val view = object : ViewAnchor {}
    private val maxJump = 1_200f

    private fun cover(
        frame: BoundingBox,
        viewBounds: BoundingBox = frame,
    ) = PostCover(Anchored(view, viewBounds), frame, list, covered = true)

    private fun box(
        t: Float,
        b: Float,
    ) = BoundingBox(0f, t, 1080f, b)

    @Test
    fun `a whole post moves with its view`() {
        val post = cover(box(1000f, 2000f))
        assertEquals(PostMove.FOLLOWED, post.follow(box(700f, 1700f), maxJump))
        assertEquals(box(700f, 1700f), post.box)
    }

    @Test
    fun `a post entering at the bottom stays covered down to the list's edge`() {
        val post = cover(box(2200f, 2400f))
        // Its view grows at the top as it enters; the bottom stays at the list's edge.
        assertEquals(PostMove.FOLLOWED, post.follow(box(1900f, 2400f), maxJump))
        assertEquals(box(1900f, 2400f), post.box)
    }

    @Test
    fun `a post split into rows takes the move of its header and keeps its cut side open`() {
        // The frame is the header and the photo below it; the photo runs past the list's bottom.
        val post = cover(box(1800f, 2400f), viewBounds = box(1800f, 1950f))
        assertEquals(PostMove.FOLLOWED, post.follow(box(1500f, 1650f), maxJump))
        assertEquals(box(1500f, 2400f), post.box)
    }

    @Test
    fun `a post leaving at the top is clipped by the list, then gone`() {
        val post = cover(box(300f, 1300f))
        assertEquals(PostMove.FOLLOWED, post.follow(box(200f, 1000f), maxJump))
        assertEquals(box(200f, 1000f), post.box)
        assertEquals(PostMove.FOLLOWED, post.follow(box(200f, 250f), maxJump))
        assertEquals(box(200f, 250f), post.box)
        // A post split into rows can leave the list before the view it follows does.
        val rows = cover(box(250f, 300f), viewBounds = box(250f, 900f))
        assertEquals(PostMove.GONE, rows.follow(box(200f, 800f), maxJump))
    }

    @Test
    fun `a view that changes size outside a scroll widens the cover to both places`() {
        val post = cover(box(1000f, 1600f))
        // "See more": the post grows at the bottom; its top stays.
        assertEquals(PostMove.FOLLOWED, post.follow(box(1000f, 1900f), maxJump))
        val b = post.box
        assertTrue("top kept: $b", b.top <= 1000f)
        assertTrue("bottom reached: $b", b.bottom >= 1600f)
    }

    @Test
    fun `a gone or reused view loses the cover's view`() {
        val post = cover(box(1000f, 2000f))
        assertEquals(PostMove.LOST, post.follow(null, maxJump))
        assertTrue(post.lost)
        assertEquals(box(1000f, 2000f), post.box)
        // A recycled list item: its view jumped further than a scroll moves in one frame.
        val jumped = cover(box(1000f, 2000f))
        assertEquals(PostMove.LOST, jumped.follow(box(2300f, 2400f), maxJump))
        // A tree read that finds the post again gives it a view to follow.
        post.resync(Anchored(view, box(900f, 1900f)), box(900f, 1900f), list)
        assertEquals(PostMove.FOLLOWED, post.follow(box(800f, 1800f), maxJump))
        assertEquals(box(800f, 1800f), post.box)
    }

    @Test
    fun `a view gone from the list's edge takes the post's cover with it`() {
        // Decision 0049: the view the cover follows reached the top of the list, then left it.
        val post = cover(box(200f, 900f), viewBounds = box(200f, 700f))
        assertEquals(PostMove.GONE, post.follow(null, maxJump))
        // Entering at the bottom, then recycled for other content.
        val entering = cover(box(2000f, 2400f))
        assertEquals(PostMove.GONE, entering.follow(box(200f, 300f), maxJump))
    }
}

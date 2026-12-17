package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.RiskEvent.TreeSnapshot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Decision 0049: a Sponsored post gets a cover over its own frame, found in the one tree walk. */
class SponsoredFramesTest {
    private val rules = AdRulesFixture.shipped()

    /** A Galaxy S942B-like screen: status bar 0 to 110, 3-button bar from 2214. */
    private val area = box(0, 110, 1080, 2214)

    private fun evaluator(
        mode: ShieldMode = ShieldMode.SMART_STRICT,
        adCoverAllowed: Boolean = true,
    ) = RiskEvaluator(rules, mode, 34, adCoverAllowed)

    private fun snapshot(
        pkg: String,
        root: UiNode,
        scrollers: List<BoundingBox> = emptyList(),
        withArea: Boolean = true,
    ) = TreeSnapshot(10, pkg, root, if (withArea) area else null, scrollers)

    // Facebook-like: a top bar, then the feed list (Litho views, no ids). Each list child is one post.

    private val feedBox = box(0, 300, 1080, 2214)

    private fun facebook(
        vararg posts: UiNode,
        scrollable: Boolean = true,
    ) = node(
        node(text = "Facebook", bounds = box(0, 110, 1080, 300)),
        node(*posts, bounds = feedBox, scrollable = scrollable),
        bounds = box(0, 0, 1080, 2340),
    )

    /** A post: a header with the page name and "Sponsored" (or a time), a photo, the buttons. Nested like Litho. */
    private fun fbPost(
        top: Int,
        bottom: Int,
        sponsored: Boolean = true,
        asDescription: Boolean = false,
    ): FakeNode {
        val label = if (sponsored) "Sponsored" else "2h"
        val tag =
            if (asDescription) {
                node(desc = label, bounds = box(160, top + 80, 400, top + 120))
            } else {
                node(
                    text = label,
                    bounds =
                        box(
                            160,
                            top + 80,
                            400,
                            top + 120,
                        ),
                )
            }
        return node(
            node(
                node(text = "Page name", bounds = box(160, top + 30, 600, top + 80)),
                node(tag, bounds = box(160, top + 80, 600, top + 120)),
                bounds = box(0, top, 1080, top + 150),
            ),
            node(bounds = box(0, top + 150, 1080, bottom - 120)),
            node(bounds = box(0, bottom - 120, 1080, bottom)),
            bounds = box(0, top, 1080, bottom),
        )
    }

    // Instagram-like: one RecyclerView; each post is split into rows (header, media, buttons) with ids.

    private val igList = box(0, 250, 1080, 2214)

    private fun instagram(vararg rows: UiNode) =
        node(
            node(*rows, id = "android:id/list", bounds = igList, scrollable = true),
            bounds = box(0, 0, 1080, 2340),
        )

    private fun igHeader(
        top: Int,
        sponsored: Boolean,
    ) = node(
        node(text = "brand", bounds = box(150, top + 20, 500, top + 70)),
        node(text = if (sponsored) "Sponsored" else "Paris", id = "$IG:id/secondary_label", bounds = box(150, top + 70, 500, top + 120)),
        id = "$IG:id/row_feed_profile_header",
        bounds = box(0, top, 1080, top + 150),
    )

    private fun igMedia(
        top: Int,
        bottom: Int,
    ) = node(id = "$IG:id/media_group", bounds = box(0, top, 1080, bottom))

    private fun igButtons(top: Int) = node(id = "$IG:id/row_feed_view_group_buttons", bounds = box(0, top, 1080, top + 130))

    @Test
    fun `a Facebook sponsored post gets its own frame and no window cover`() {
        val post = fbPost(1000, 2000)
        val risk = evaluator()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(300, 1000, sponsored = false), post)))
        assertEquals(RiskLevel.NORMAL, assessment.level)
        assertEquals(RiskReason.NONE, assessment.reason)
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 1000, 1080, 2000), frame.bounds)
        assertEquals(feedBox, frame.list)
        assertSame(post, frame.view)
        assertNull(risk.frameMiss)
    }

    @Test
    fun `a label in a content description counts, and two labels in one post give one frame`() {
        val post = fbPost(1000, 2000, asDescription = true)
        val twice = post.copy(contentDescription = "Sponsored")
        val risk = evaluator()
        risk.onEvent(snapshot(FACEBOOK, facebook(twice)))
        assertEquals(box(0, 1000, 1080, 2000), risk.sponsoredFrames.single().bounds)
    }

    @Test
    fun `an Instagram post split into rows takes its rows up to the next header`() {
        val sponsoredHeader = igHeader(1430, sponsored = true)
        val root =
            instagram(
                igHeader(250, sponsored = false),
                igMedia(400, 1300),
                igButtons(1300),
                sponsoredHeader,
                igMedia(1580, 2214),
            )
        val risk = evaluator()
        assertEquals(RiskLevel.NORMAL, risk.onEvent(snapshot(IG, root)).level)
        val frame = risk.sponsoredFrames.single()
        // The media row runs past the list's bottom: the list cuts the post, so it is kept, clipped.
        assertEquals(box(0, 1430, 1080, 2214), frame.bounds)
        assertEquals(2, frame.rows)
        assertSame(sponsoredHeader, frame.view)
    }

    @Test
    fun `the rows stop at the next post's header`() {
        val root =
            instagram(
                igHeader(250, sponsored = true),
                igMedia(400, 1300),
                igButtons(1300),
                igHeader(1430, sponsored = false),
                igMedia(1580, 2214),
            )
        val risk = evaluator()
        risk.onEvent(snapshot(IG, root))
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 250, 1080, 1430), frame.bounds)
        assertEquals(3, frame.rows)
    }

    @Test
    fun `two sponsored posts get two frames`() {
        val risk = evaluator()
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(300, 1200), fbPost(1200, 2100))))
        assertEquals(listOf(box(0, 300, 1080, 1200), box(0, 1200, 1080, 2100)), risk.sponsoredFrames.map { it.bounds })
        assertEquals(RiskReason.NONE, risk.assess(20).reason)
    }

    @Test
    fun `a post partly off screen is clipped to the draw area, at any height while the list cuts it`() {
        val risk = evaluator()
        // Entering at the bottom: 314 px show, under 15% of the area, but the list cuts the post.
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1900, 2700))))
        assertEquals(box(0, 1900, 1080, 2214), risk.sponsoredFrames.single().bounds)
        // Leaving at the top, under the top bar: clipped to the list.
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(0, 700))))
        assertEquals(box(0, 300, 1080, 700), risk.sponsoredFrames.single().bounds)
    }

    @Test
    fun `with no scrolling ancestor the window is covered`() {
        val risk = evaluator()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000), scrollable = false)))
        assertEquals(RiskAssessment(RiskLevel.HIGH, RiskReason.SPONSORED_POST, null), assessment)
        assertTrue(risk.sponsoredFrames.isEmpty())
        assertEquals(FrameMiss.NO_LIST, risk.frameMiss)
    }

    @Test
    fun `a view that sent scroll events counts as the list`() {
        val risk = evaluator()
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000), scrollable = false), scrollers = listOf(feedBox)))
        assertEquals(box(0, 1000, 1080, 2000), risk.sponsoredFrames.single().bounds)
    }

    @Test
    fun `a view marked scrollable wins over one that only sent scroll events`() {
        // A full-screen pager page: the pager scrolls, the page sent the events. The page is the post.
        val page = node(node(text = "Sponsored", bounds = box(40, 1900, 400, 1950)), bounds = box(0, 110, 1080, 2214))
        val root = node(page, bounds = box(0, 110, 1080, 2214), scrollable = true)
        val risk = evaluator()
        risk.onEvent(snapshot(IG, root, scrollers = listOf(box(0, 110, 1080, 2214))))
        assertEquals(box(0, 110, 1080, 2214), risk.sponsoredFrames.single().bounds)
    }

    @Test
    fun `a tiny frame is rejected and the window is covered`() {
        // The label itself is the list's child: a frame as small as the label.
        val narrow = node(text = "Sponsored", bounds = box(40, 1000, 300, 1050))
        val risk = evaluator()
        assertEquals(RiskLevel.HIGH, risk.onEvent(snapshot(FACEBOOK, facebook(narrow))).level)
        assertEquals(FrameMiss.NARROW, risk.frameMiss)
        // A full-width row of 100 px that the list does not cut.
        val short = node(node(text = "Sponsored", bounds = box(40, 1000, 300, 1050)), bounds = box(0, 980, 1080, 1080))
        assertEquals(RiskLevel.HIGH, risk.onEvent(snapshot(FACEBOOK, facebook(short))).level)
        assertEquals(FrameMiss.SHORT, risk.frameMiss)
    }

    @Test
    fun `a label whose post is off screen is no trigger`() {
        val risk = evaluator()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(300, 1200, sponsored = false), fbPost(2300, 3000))))
        assertEquals(RiskReason.NONE, assessment.reason)
        assertTrue(risk.sponsoredFrames.isEmpty())
        assertNull(risk.frameMiss)
    }

    @Test
    fun `a label on screen whose post has no visible part covers the window`() {
        val label = node(text = "Sponsored", bounds = box(40, 1000, 300, 1050))
        val empty = node(node(label, bounds = box(0, 0, 0, 0)), bounds = box(0, 0, 0, 0))
        val risk = evaluator()
        assertEquals(RiskLevel.HIGH, risk.onEvent(snapshot(FACEBOOK, facebook(empty))).level)
        assertEquals(FrameMiss.OFF_SCREEN, risk.frameMiss)
    }

    @Test
    fun `more sponsored posts than the cap cover the window`() {
        val posts = (0 until SponsoredFrames.MAX_POSTS + 1).map { fbPost(300 + it * 380, 300 + (it + 1) * 380) }
        val risk = evaluator()
        assertEquals(RiskLevel.HIGH, risk.onEvent(snapshot(FACEBOOK, facebook(*posts.toTypedArray()))).level)
        assertEquals(FrameMiss.TOO_MANY, risk.frameMiss)
    }

    @Test
    fun `the start of a Reel still covers the window`() {
        val root =
            node(
                instagram(igHeader(250, sponsored = true), igMedia(400, 1300)),
                node(id = "$IG:id/clips_viewer_view_pager", bounds = box(0, 0, 10, 10)),
                bounds = box(0, 0, 1080, 2340),
            )
        val risk = evaluator()
        val assessment = risk.onEvent(snapshot(IG, root))
        assertEquals(RiskLevel.HIGH, assessment.level)
        assertEquals(RiskReason.SHORT_VIDEO_START, assessment.reason)
        assertEquals(1, risk.sponsoredFrames.size)
    }

    @Test
    fun `without an area a label covers the window, as before`() {
        val risk = evaluator()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000)), withArea = false))
        assertEquals(RiskReason.SPONSORED_POST, assessment.reason)
        assertTrue(risk.sponsoredFrames.isEmpty())
    }

    @Test
    fun `frames the shield cannot follow cover the window until the next walk`() {
        val risk = evaluator()
        val tree = facebook(fbPost(1000, 2000))
        risk.onEvent(snapshot(FACEBOOK, tree))
        risk.rejectSponsoredFrames(FrameMiss.NO_VIEW)
        assertEquals(RiskReason.SPONSORED_POST, risk.assess(20).reason)
        assertTrue(risk.sponsoredFrames.isEmpty())
        assertEquals(FrameMiss.NO_VIEW, risk.frameMiss)
        risk.onEvent(snapshot(FACEBOOK, tree))
        assertEquals(1, risk.sponsoredFrames.size)
    }

    @ParameterizedTest
    @EnumSource(value = ShieldMode::class, names = ["BLUR", "STRICT_EVERYWHERE"])
    fun `only cover risky moments first gets frames`(mode: ShieldMode) {
        val risk = evaluator(mode)
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000))))
        assertTrue(risk.sponsoredFrames.isEmpty())
    }

    @Test
    fun `switches that turn sponsored posts off leave no frames`() {
        val risk = evaluator()
        val tree = facebook(fbPost(1000, 2000))
        risk.onEvent(snapshot(FACEBOOK, tree))
        risk.coverFirstSponsored = false
        assertTrue(risk.sponsoredFrames.isEmpty())
        risk.coverFirstSponsored = true
        risk.hidePeople = false
        assertTrue(risk.sponsoredFrames.isEmpty())
        // Without ad covering a label stays a hint: no frame, no cover.
        val hint = evaluator(adCoverAllowed = false)
        assertEquals(RiskReason.AD_HINT, hint.onEvent(snapshot(FACEBOOK, tree)).reason)
        assertTrue(hint.sponsoredFrames.isEmpty())
    }

    @Test
    fun `another app forgets the frames`() {
        val risk = evaluator()
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000))))
        risk.onEvent(RiskEvent.WindowChanged(20, "com.example", "Main"))
        assertTrue(risk.sponsoredFrames.isEmpty())
    }

    @Test
    fun `the walk gives each node its ancestors, root first`() {
        val leaf = node(text = "leaf")
        val mid = node(leaf, text = "mid")
        val sibling = node(text = "sibling")
        val root = node(mid, sibling, text = "root")
        val seen = ArrayList<Pair<String, List<String>>>()
        walkWithAncestors(root, 100) { n, ancestors ->
            seen.add(n.text!! to ancestors.map { it.text!! })
            false
        }
        assertEquals(
            listOf(
                "root" to emptyList(),
                "mid" to listOf("root"),
                "leaf" to listOf("root", "mid"),
                "sibling" to listOf("root"),
            ),
            seen,
        )
    }

    private companion object {
        const val FACEBOOK = "com.facebook.katana"
        const val IG = "com.instagram.android"

        fun box(
            l: Int,
            t: Int,
            r: Int,
            b: Int,
        ) = BoundingBox(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
    }
}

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

    // Instagram, from its view hierarchy (2026-12-17): the feed list (android:id/list) holds Litho rows
    // with no view id. A photo post is a header row, a photo row, a buttons row and sometimes a 31 px
    // row. A video post is one row with the video and, over its top, the header; then a buttons row.
    // The Sponsored text is in `secondary_label`, inside `row_feed_profile_header`.

    /** Under the status bar; it runs on under the 3-button bar. */
    private val igList = box(0, 110, 1080, 2335)

    private fun ig(vararg rows: UiNode) =
        node(
            node(*rows, id = "android:id/list", cls = "com.instagram.feed.MainFeedRecyclerView", bounds = igList, scrollable = true),
            bounds = box(0, 0, 1080, 2340),
        )

    /** A node as Android reports it: its bounds cut by the list; empty and unseen once off it. */
    private fun ig(
        vararg children: UiNode,
        top: Int,
        bottom: Int,
        left: Int = 0,
        right: Int = 1080,
        id: String? = null,
        text: String? = null,
    ): FakeNode {
        val shown = SponsoredFrames.clip(box(left, top, right, bottom), igList)
        return node(*children, text = text, id = id?.let { "$IG:id/$it" }, bounds = shown ?: box(0, 0, 0, 0), visible = shown != null)
    }

    private fun igHeader(
        top: Int,
        label: String,
        name: String,
    ) = ig(
        ig(
            ig(top = top + 29, bottom = top + 108, left = 39, right = 118),
            top = top,
            bottom = top + 137,
            right = 128,
            id = "feed_header_avatar_tap_target",
        ),
        ig(top = top, bottom = top + 66, left = 128, right = 965, id = "row_feed_photo_profile_name", text = name),
        ig(top = top + 5, bottom = top + 132, left = 965, id = "media_option_button"),
        ig(top = top + 66, bottom = top + 137, left = 128, right = 965, id = "secondary_label", text = label),
        top = top,
        bottom = top + 137,
        id = "row_feed_profile_header",
    )

    private fun headerRow(
        top: Int,
        label: String = "Sponsored",
        name: String = "brand",
    ) = ig(igHeader(top, label, name), top = top, bottom = top + 137)

    private fun photoRow(top: Int) = ig(ig(top = top, bottom = top + 1440, id = "row_feed_photo_imageview"), top = top, bottom = top + 1440)

    private fun buttonsRow(top: Int) =
        ig(
            ig(top = top, bottom = top + 121, id = "row_feed_view_group_buttons"),
            top = top,
            bottom =
                top + 253,
        )

    private fun spacerRow(top: Int) = ig(top = top, bottom = top + 31)

    private fun videoRow(
        top: Int,
        label: String = "Sponsored",
        name: String = "brand",
    ) = ig(
        ig(ig(top = top, bottom = top + 1920, id = "media_group"), top = top, bottom = top + 1920, id = "video_container"),
        igHeader(top, label, name),
        top = top,
        bottom = top + 1920,
    )

    // Rows that carry their own view ids, as the first guess at Instagram's tree had them.

    private val idList = box(0, 250, 1080, 2214)

    private fun idRows(vararg rows: UiNode) =
        node(
            node(*rows, id = "android:id/list", bounds = idList, scrollable = true),
            bounds = box(0, 0, 1080, 2340),
        )

    private fun idHeader(
        top: Int,
        sponsored: Boolean,
    ) = node(
        node(text = "brand", bounds = box(150, top + 20, 500, top + 70)),
        node(text = if (sponsored) "Sponsored" else "Paris", id = "$IG:id/secondary_label", bounds = box(150, top + 70, 500, top + 120)),
        id = "$IG:id/row_feed_profile_header",
        bounds = box(0, top, 1080, top + 150),
    )

    private fun idMedia(
        top: Int,
        bottom: Int,
    ) = node(id = "$IG:id/media_group", bounds = box(0, top, 1080, bottom))

    private fun idButtons(top: Int) = node(id = "$IG:id/row_feed_view_group_buttons", bounds = box(0, top, 1080, top + 130))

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
    fun `an Instagram photo post takes its header, photo, buttons and short rows, up to the next header`() {
        val photo = photoRow(337)
        val root =
            ig(
                buttonsRow(-53),
                headerRow(200),
                photo,
                buttonsRow(1777),
                spacerRow(2030),
                headerRow(2061, label = "Paris", name = "friend"),
                photoRow(2198),
            )
        val risk = evaluator()
        assertEquals(RiskLevel.NORMAL, risk.onEvent(snapshot(IG, root)).level)
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 200, 1080, 2061), frame.bounds)
        assertEquals(4, frame.rows)
        assertSame(photo, frame.view, "the largest row, the last to leave the list")
        assertEquals("brand", frame.label.sponsor)
        assertEquals("Sponsored", frame.label.match)
    }

    @Test
    fun `an Instagram video post holds its header and video in one row, and takes the buttons row after it`() {
        val video = videoRow(110)
        val risk = evaluator()
        risk.onEvent(snapshot(IG, ig(video, buttonsRow(2030), headerRow(2283, label = "Paris"))))
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 110, 1080, 2214), frame.bounds)
        assertEquals(2, frame.rows)
        assertSame(video, frame.view)
        assertEquals("brand", frame.label.sponsor)
    }

    @Test
    fun `a video row whose header is far above the screen covers only what shows of its post`() {
        // Instagram's dump: the row runs from -1788 to 132. Its label is off screen and unseen.
        val buttons = buttonsRow(132)
        val root = ig(videoRow(-1788), buttons, headerRow(385, label = "Paris"), photoRow(522))
        val risk = evaluator()
        assertEquals(RiskReason.NONE, risk.onEvent(snapshot(IG, root)).reason)
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 110, 1080, 385), frame.bounds)
        assertSame(buttons, frame.view)
        assertEquals(1, risk.sponsoredLabels.size)
    }

    @Test
    fun `two Instagram sponsored posts get two frames, each up to the next header`() {
        val root = ig(headerRow(110, name = "a"), photoRow(247), buttonsRow(1687), headerRow(1940, name = "b"), photoRow(2077))
        val risk = evaluator()
        risk.onEvent(snapshot(IG, root))
        assertEquals(listOf(box(0, 110, 1080, 1940), box(0, 1940, 1080, 2214)), risk.sponsoredFrames.map { it.bounds })
        assertEquals(listOf(3, 2), risk.sponsoredFrames.map { it.rows })
        assertEquals(listOf("a", "b"), risk.sponsoredLabels.map { it.sponsor })
    }

    @Test
    fun `a header row scrolled partly off the top starts the frame at the list's edge`() {
        val root = ig(headerRow(50), photoRow(187), buttonsRow(1627), spacerRow(1880), headerRow(1911, label = "Paris"))
        val risk = evaluator()
        risk.onEvent(snapshot(IG, root))
        val frame = risk.sponsoredFrames.single()
        assertEquals(box(0, 110, 1080, 1911), frame.bounds)
        assertEquals(4, frame.rows)
    }

    @Test
    fun `a post takes at most 6 rows`() {
        val rows = (0 until 8).map { i -> ig(top = 247 + i * 100, bottom = 347 + i * 100) }
        val risk = evaluator()
        risk.onEvent(snapshot(IG, ig(headerRow(110), *rows.toTypedArray())))
        assertEquals(box(0, 110, 1080, 747), risk.sponsoredFrames.single().bounds)
        assertEquals(SponsoredFrames.MAX_ROWS, risk.sponsoredFrames.single().rows)
    }

    @Test
    fun `rows with their own view ids still group, up to the next row with that id`() {
        val media = idMedia(1580, 2214)
        val sponsoredLast =
            idRows(idHeader(250, sponsored = false), idMedia(400, 1300), idButtons(1300), idHeader(1430, sponsored = true), media)
        val risk = evaluator()
        assertEquals(RiskLevel.NORMAL, risk.onEvent(snapshot(IG, sponsoredLast)).level)
        val frame = risk.sponsoredFrames.single()
        // The media row runs past the list's bottom: the list cuts the post, so it is kept, clipped.
        assertEquals(box(0, 1430, 1080, 2214), frame.bounds)
        assertEquals(2, frame.rows)
        assertSame(media, frame.view)
        val sponsoredFirst =
            idRows(
                idHeader(250, sponsored = true),
                idMedia(400, 1300),
                idButtons(1300),
                idHeader(1430, sponsored = false),
                idMedia(1580, 2214),
            )
        risk.onEvent(snapshot(IG, sponsoredFirst))
        assertEquals(box(0, 250, 1080, 1430), risk.sponsoredFrames.single().bounds)
        assertEquals(3, risk.sponsoredFrames.single().rows)
    }

    @Test
    fun `the sponsor is the first text in the post's header that is no label, else a description`() {
        val risk = evaluator()
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000))))
        assertEquals("Page name", risk.sponsoredLabels.single().sponsor)
        val described =
            node(
                node(
                    node(desc = "Sponsored", bounds = box(160, 1080, 400, 1120)),
                    node(desc = "  Shop name  ", bounds = box(160, 1030, 600, 1080)),
                    bounds = box(0, 1000, 1080, 1150),
                ),
                node(bounds = box(0, 1150, 1080, 2000)),
                bounds = box(0, 1000, 1080, 2000),
            )
        risk.onEvent(snapshot(FACEBOOK, facebook(described)))
        assertEquals("Shop name", risk.sponsoredLabels.single().sponsor)
    }

    @Test
    fun `a missed frame keeps the label's path from the list down, without text, for the debug log`() {
        // A header with no rows after it before the next header: 137 px that the list does not cut.
        val root = ig(headerRow(110, label = "Paris"), photoRow(247), headerRow(1687), headerRow(1824, label = "Paris"))
        val risk = evaluator()
        assertEquals(RiskReason.SPONSORED_POST, risk.onEvent(snapshot(IG, root)).reason)
        assertEquals(FrameMiss.SHORT, risk.frameMiss)
        val line = risk.missLabel!!.describe()
        assertTrue(
            line.startsWith("\"Sponsored\": 0 android:list MainFeedRecyclerView (0,110 1080x2225) scroll > 2 - - (0,1687 1080x137)"),
            line,
        )
        assertTrue(line.contains("> 0 row_feed_profile_header - (0,1687 1080x137) > 3 secondary_label - (128,1753 837x71)"), line)
        assertTrue(line.endsWith("| rows 4: - (0,110 1080x137); - (0,247 1080x1440); - (0,1687 1080x137); - (0,1824 1080x137)"), line)
        assertTrue(!line.contains("brand") && !line.contains("Paris"), line)
    }

    @Test
    fun `a label Android marks unseen raises no risk without a post on screen`() {
        val hidden = node(text = "Sponsored", bounds = box(40, 1000, 300, 1050), visible = false)
        val risk = evaluator()
        assertEquals(RiskReason.NONE, risk.onEvent(snapshot(FACEBOOK, node(hidden, bounds = box(0, 0, 1080, 2340)))).reason)
        assertNull(risk.frameMiss)
        assertEquals(RiskReason.NONE, risk.onEvent(snapshot(FACEBOOK, node(hidden), withArea = false)).reason)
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
                ig(headerRow(250), photoRow(387)),
                node(id = "$IG:id/clips_viewer_view_pager", bounds = box(0, 110, 1080, 2214)),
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
        // Decision 0059: Hide people while scrolling off keeps the frames; Cover full-screen ads does not matter.
        risk.hidePeople = false
        risk.coverAds = false
        assertEquals(1, risk.sponsoredFrames.size)
        // Without ad covering a label stays a hint: no frame, no cover.
        val hint = evaluator(adCoverAllowed = false)
        assertEquals(RiskReason.AD_HINT, hint.onEvent(snapshot(FACEBOOK, tree)).reason)
        assertTrue(hint.sponsoredFrames.isEmpty())
    }

    // Decision 0059: "Hide people while scrolling" off. A Sponsored post is a special case in cover
    // risky moments first only. Inside it the shield works as with the switch on.

    private fun switchOff(
        mode: ShieldMode = ShieldMode.SMART_STRICT,
        api: Int = 34,
        adCoverAllowed: Boolean = true,
    ) = RiskEvaluator(rules, mode, api, adCoverAllowed).apply { hidePeople = false }

    @Test
    fun `with the switch off each sponsored post gets its frame, with no window-wide risk`() {
        val risk = switchOff()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(300, 1000, sponsored = false), fbPost(1000, 2000))))
        assertEquals(RiskAssessment(RiskLevel.NORMAL, RiskReason.NONE, null), assessment)
        assertEquals(box(0, 1000, 1080, 2000), risk.sponsoredFrames.single().bounds)
        assertEquals(1, risk.sponsoredLabels.size)
        assertEquals(SpecialCase.SPONSORED, risk.specialCase)
    }

    @Test
    fun `with the switch off a label with no frame covers the window, as with the switch on`() {
        val risk = switchOff()
        val assessment = risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000), scrollable = false)))
        assertEquals(RiskReason.SPONSORED_POST, assessment.reason)
        assertEquals(RiskLevel.HIGH, assessment.level)
        assertTrue(risk.sponsoredFrames.isEmpty())
        assertEquals(FrameMiss.NO_LIST, risk.frameMiss)
        assertEquals(SpecialCase.SPONSORED, risk.specialCase)
    }

    @ParameterizedTest
    @EnumSource(value = ShieldMode::class, names = ["BLUR", "STRICT_EVERYWHERE"])
    fun `with the switch off only cover risky moments first gets frames`(mode: ShieldMode) {
        val risk = switchOff(mode)
        risk.onEvent(snapshot(FACEBOOK, facebook(fbPost(1000, 2000))))
        assertTrue(risk.sponsoredFrames.isEmpty())
        assertTrue(risk.sponsoredLabels.isEmpty())
        assertNull(risk.specialCase)
    }

    @Test
    fun `with the switch off no frames without the sponsored switch, ad covering or android 14`() {
        val tree = facebook(fbPost(1000, 2000))
        val noSwitch = switchOff().apply { coverFirstSponsored = false }
        for (risk in listOf(noSwitch, switchOff(adCoverAllowed = false), switchOff(api = 33))) {
            risk.onEvent(snapshot(FACEBOOK, tree))
            assertTrue(risk.sponsoredFrames.isEmpty())
            assertTrue(risk.sponsoredLabels.isEmpty())
            assertEquals(RiskLevel.NORMAL, risk.assess(20).level)
            assertNull(risk.specialCase)
        }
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

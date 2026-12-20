package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0061: which covers are frosted, and how the frosted windows follow them. */
class FrostPlanTest {
    private val frosted = FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.FROSTED, frostStrength = 50)
    private val area = BoundingBox(0f, 136f, 1080f, 2274f)

    // FrostRules

    @Test
    fun `the standard look frosts nothing, in every mode`() {
        for (mode in ShieldMode.entries) {
            assertNull(FrostRules.frost(FilterSettings(GenderTarget.WOMEN, shieldMode = mode), 36, null, peek = false, density = 2.625f))
        }
        assertNull(FrostRules.frost(null, 36, null, peek = false, density = 2.625f))
    }

    @Test
    fun `frosted covers carry the radius in pixels`() {
        assertEquals(Frost(126), FrostRules.frost(frosted, 34, ShroudReason.AD, peek = false, density = 2.625f))
        assertEquals(Frost(126), FrostRules.frost(frosted, 31, ShroudReason.COVER_FIRST, peek = false, density = 2.625f))
    }

    /** Decision 0060: Android 11 to 13 find the ad cover in a peek frame by its slate. */
    @Test
    fun `android 11 to 13 keep a full-screen ad's cover and everything under it solid`() {
        assertNull(FrostRules.frost(frosted, 33, ShroudReason.AD, peek = false, density = 2.625f))
        assertNull(FrostRules.frost(frosted, 31, ShroudReason.AD, peek = false, density = 2.625f))
        // People covers with no ad cover stay frosted there.
        assertNotNull(FrostRules.frost(frosted, 33, null, peek = false, density = 2.625f))
    }

    @Test
    fun `a peek frosts nothing`() {
        assertNull(FrostRules.frost(frosted, 34, ShroudReason.AD, peek = true, density = 2.625f))
    }

    // FrostTargets

    @Test
    fun `a window cover without holes is one piece`() {
        assertEquals(listOf(area), FrostTargets.pieces(area, emptyList()))
    }

    @Test
    fun `corner peeks split the ad cover into three pieces that leave the corners open`() {
        val side = 147f
        val corners = OverlayLayout.cornerPeeks(area, side, emptyList()).filterNotNull()
        val pieces = FrostTargets.pieces(area, corners)
        assertEquals(
            listOf(
                BoundingBox(0f, 283f, 1080f, 2127f),
                BoundingBox(147f, 136f, 933f, 283f),
                BoundingBox(147f, 2127f, 933f, 2274f),
            ),
            pieces,
        )
        for (piece in pieces) for (corner in corners) assertEquals(0f, piece.intersection(corner))
        // Together they cover the whole cover but its corners.
        assertEquals(area.area - corners.sumOf { it.area.toDouble() }.toFloat(), pieces.sumOf { it.area.toDouble() }.toFloat(), 1f)
    }

    @Test
    fun `a hole over the X splits a band, and only the biggest pieces are frosted`() {
        val x = BoundingBox(900f, 200f, 1000f, 300f)
        val pieces = FrostTargets.pieces(area, listOf(x))
        assertTrue(pieces.none { it.intersection(x) > 0f })
        assertEquals(4, pieces.size)
        val scene = OverlayScene(HideStyle.COVER, emptyList(), Shroud(area, ShroudReason.AD, listOf(x)), frost = Frost(126))
        val targets = FrostTargets.of(scene, 21f)
        assertEquals(FrostTargets.MAX_SHROUD_PIECES, targets.size)
        assertEquals(pieces.take(FrostTargets.MAX_SHROUD_PIECES), targets.map { it.rect })
    }

    @Test
    fun `no frost, no targets`() {
        val scene = OverlayScene(HideStyle.COVER, listOf(Patch(1, BoundingBox(10f, 200f, 300f, 600f))), null)
        assertTrue(FrostTargets.of(scene, 21f).isEmpty())
        assertTrue(FrostTargets.of(scene.copy(frost = Frost(126), peek = true), 21f).isEmpty())
    }

    @Test
    fun `a screen that cannot be checked stays solid`() {
        val scene = OverlayScene(HideStyle.COVER, emptyList(), Shroud(area, ShroudReason.PROTECTED_SCREEN), frost = Frost(126))
        assertTrue(FrostTargets.of(scene, 21f).isEmpty())
    }

    @Test
    fun `people under a frosted window cover get no window of their own`() {
        val inside = Patch(1, BoundingBox(100f, 400f, 900f, 1800f))
        val scene = OverlayScene(HideStyle.COVER, listOf(inside), Shroud(area, ShroudReason.COVER_FIRST), frost = Frost(126))
        assertEquals(listOf(FrostKey.Shroud(0)), FrostTargets.of(scene, 21f).map { it.key })
    }

    @Test
    fun `window covers come first, then posts, then the biggest people, up to the cap`() {
        val people =
            (1..6).map { Patch(it, BoundingBox(0f, it * 300f, it * 100f, it * 300f + 200f)) }
        val post = Shroud(BoundingBox(0f, 200f, 1080f, 260f), ShroudReason.POST)
        val scene = OverlayScene(HideStyle.COVER, people, null, posts = listOf(post), frost = Frost(126))
        val targets = FrostTargets.of(scene, 21f)
        assertEquals(FrostTargets.MAX_WINDOWS, targets.size)
        assertEquals(
            listOf(FrostKey.Post(0), FrostKey.Person(6), FrostKey.Person(5), FrostKey.Person(4)),
            targets.map { it.key },
        )
        assertEquals(21f, targets[1].cornerPx)
        assertEquals(0f, targets[0].cornerPx)
    }

    // FrostPlanner

    private val box = BoundingBox(100f, 400f, 600f, 1000f)
    private val person = FrostTarget(FrostKey.Person(1), box, 21f)

    @Test
    fun `a new cover gets its window at once, but no glass until the window drew`() {
        val planner = FrostPlanner()
        val first = planner.plan(listOf(person), available = true, nowMillis = 1_000, radiusPx = 126)
        assertEquals(listOf(FrostOp.Place(0, box, 21f, 126)), first.ops)
        assertTrue(first.glass.isEmpty())
        assertTrue(planner.confirm(0, box))
        val drawn = planner.plan(listOf(person), available = true, nowMillis = 1_050, radiusPx = 126)
        assertTrue(drawn.ops.isEmpty())
        assertEquals(mapOf<FrostKey, BoundingBox>(FrostKey.Person(1) to box), drawn.glass)
    }

    @Test
    fun `blur off hides every window, and the covers stay solid`() {
        val planner = shown()
        val off = planner.plan(listOf(person), available = false, nowMillis = 2_000, radiusPx = 126)
        assertEquals(listOf<FrostOp>(FrostOp.Hide(0)), off.ops)
        assertTrue(off.glass.isEmpty())
        assertEquals(0, planner.windowsUp)
        // Blur back on: the window shows again, glass after its frame.
        val on = planner.plan(listOf(person), available = true, nowMillis = 3_000, radiusPx = 126)
        assertEquals(listOf(FrostOp.Place(0, box, 21f, 126)), on.ops)
        assertTrue(on.glass.isEmpty())
    }

    @Test
    fun `a small move keeps glass only where the old and new places overlap`() {
        val planner = shown()
        val moved = BoundingBox(100f, 380f, 600f, 980f)
        val frame = planner.plan(listOf(person.copy(rect = moved)), available = true, nowMillis = 2_000, radiusPx = 126)
        assertEquals(listOf(FrostOp.Place(0, moved, 21f, 126)), frame.ops)
        assertEquals(BoundingBox(100f, 400f, 600f, 980f), frame.glass[FrostKey.Person(1)])
        planner.confirm(0, moved)
        assertEquals(moved, planner.plan(listOf(person.copy(rect = moved)), true, 2_050, 126).glass[FrostKey.Person(1)])
    }

    @Test
    fun `a window that has not drawn yet does not move again, and nothing spins`() {
        val planner = shown()
        val a = BoundingBox(100f, 380f, 600f, 980f)
        planner.plan(listOf(person.copy(rect = a)), true, 2_000, 126)
        val b = BoundingBox(100f, 360f, 600f, 960f)
        val waiting = planner.plan(listOf(person.copy(rect = b)), true, 2_200, 126)
        assertTrue(waiting.ops.isEmpty())
        assertNull(waiting.retryAtMillis)
        // A frame for an old place does not count.
        assertEquals(false, planner.confirm(0, box))
    }

    @Test
    fun `moves are spaced out, with a retry in the future`() {
        val planner = shown()
        val a = BoundingBox(100f, 380f, 600f, 980f)
        planner.plan(listOf(person.copy(rect = a)), true, 2_000, 126)
        planner.confirm(0, a)
        val b = BoundingBox(100f, 360f, 600f, 960f)
        val soon = planner.plan(listOf(person.copy(rect = b)), true, 2_040, 126)
        assertTrue(soon.ops.isEmpty())
        assertEquals(2_000 + FrostPlanner.MIN_OP_INTERVAL_MILLIS, soon.retryAtMillis)
        assertEquals(listOf(FrostOp.Place(0, b, 21f, 126)), planner.plan(listOf(person.copy(rect = b)), true, 2_100, 126).ops)
    }

    @Test
    fun `a fast move hides the window until the cover stops`() {
        val planner = shown()
        val far = BoundingBox(100f, 900f, 600f, 1500f)
        val gone = planner.plan(listOf(person.copy(rect = far)), true, 2_000, 126)
        assertEquals(listOf<FrostOp>(FrostOp.Hide(0)), gone.ops)
        assertTrue(gone.glass.isEmpty())
        val stillMoving = BoundingBox(100f, 1000f, 600f, 1600f)
        val moving = planner.plan(listOf(person.copy(rect = stillMoving)), true, 2_150, 126)
        assertTrue(moving.ops.isEmpty())
        assertTrue(moving.retryAtMillis!! > 2_150)
        val stopped = planner.plan(listOf(person.copy(rect = stillMoving)), true, 2_150 + FrostPlanner.SETTLE_MILLIS, 126)
        assertEquals(listOf(FrostOp.Place(0, stillMoving, 21f, 126)), stopped.ops)
    }

    @Test
    fun `a gone cover hides its window, and a new one takes it`() {
        val planner = shown()
        val other = FrostTarget(FrostKey.Person(2), BoundingBox(700f, 400f, 1000f, 800f), 21f)
        // The new cover is far from the window: it hides, then shows at the new cover.
        val frame = planner.plan(listOf(other), true, 2_000, 126)
        assertEquals(listOf<FrostOp>(FrostOp.Hide(0)), frame.ops)
        assertTrue(frame.glass.isEmpty())
        val next = planner.plan(listOf(other), true, 2_000 + FrostPlanner.SETTLE_MILLIS, 126)
        assertEquals(listOf(FrostOp.Place(0, other.rect, 21f, 126)), next.ops)
        assertEquals(listOf<FrostOp>(FrostOp.Hide(0)), planner.plan(emptyList(), true, 3_000, 126).ops)
    }

    @Test
    fun `a new strength changes the radius in place and keeps the glass`() {
        val planner = shown()
        val frame = planner.plan(listOf(person), true, 2_000, 168)
        assertEquals(listOf(FrostOp.Place(0, box, 21f, 168)), frame.ops)
        assertEquals(box, frame.glass[FrostKey.Person(1)])
    }

    @Test
    fun `no more windows than the cap`() {
        val planner = FrostPlanner(maxWindows = 2)
        val targets = (1..5).map { FrostTarget(FrostKey.Person(it), BoundingBox(0f, it * 300f, 200f, it * 300f + 200f)) }
        val frame = planner.plan(targets, true, 1_000, 126)
        assertEquals(2, frame.ops.size)
        assertEquals(2, planner.windowsUp)
    }

    @Test
    fun `windows sit on whole pixels and hold the whole cover`() {
        assertEquals(BoundingBox(10f, 20f, 31f, 41f), FrostPlanner.outward(BoundingBox(10.4f, 20.6f, 30.2f, 40.9f)))
    }

    private fun shown(): FrostPlanner =
        FrostPlanner().also {
            it.plan(listOf(person), available = true, nowMillis = 1_000, radiusPx = 126)
            it.confirm(0, box)
        }
}

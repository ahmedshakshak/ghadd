package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.FrostStrength
import com.ghadd.core.policy.RiskEvaluator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** Frosted covers in a scene (decision 0061): the blur radius in screen pixels. */
data class Frost(
    val radiusPx: Int,
)

/** Which covers may be frosted. Pure. */
internal object FrostRules {
    /**
     * The frost of a scene, or null for the standard look. [apiLevel] is the level the shield acts
     * for. Android 11 to 13 keep a full-screen ad's cover solid: an ad peek finds that cover by its
     * slate colour (decision 0060), and no frosted window may stay up under a peek.
     */
    fun frost(
        settings: FilterSettings?,
        apiLevel: Int,
        shroud: ShroudReason?,
        peek: Boolean,
        density: Float,
    ): Frost? {
        if (settings?.coverLook != CoverLook.FROSTED || peek) return null
        if (apiLevel < RiskEvaluator.MIN_COVER_FIRST_API && shroud == ShroudReason.AD) return null
        return Frost(FrostStrength.radiusPx(settings.frostStrength, density))
    }
}

/** One frosted cover. A shroud with holes gives several pieces. */
internal sealed interface FrostKey {
    data class Person(
        val trackId: Int,
    ) : FrostKey

    data class Post(
        val index: Int,
    ) : FrostKey

    data class Shroud(
        val piece: Int,
    ) : FrostKey
}

/** A cover to frost: [rect] in screen pixels, [cornerPx] the round corners it is drawn with. */
internal data class FrostTarget(
    val key: FrostKey,
    val rect: BoundingBox,
    val cornerPx: Float = 0f,
)

/** The frosted covers of a scene, in priority order: window covers first, then posts, then the biggest people. Pure. */
internal object FrostTargets {
    /**
     * Frosted windows a scene may use. Each one blurs everything behind it on its own pass, so a slow
     * phone pays for every window. Covers past this stay solid.
     */
    const val MAX_WINDOWS = 4

    /** A window cover with holes is split; its biggest pieces are frosted, up to this many. */
    const val MAX_SHROUD_PIECES = 3

    /** A cover this much inside a frosted window cover needs no window of its own. */
    const val INSIDE_SHARE = 0.9f

    fun of(
        scene: OverlayScene,
        personCornerPx: Float,
    ): List<FrostTarget> {
        if (scene.frost == null || scene.peek) return emptyList()
        val out = ArrayList<FrostTarget>(MAX_WINDOWS)
        val shroud = scene.shroud
        // A screen that cannot be checked stays solid: nothing under it was ever seen.
        if (shroud != null && shroud.reason != ShroudReason.PROTECTED_SCREEN) {
            pieces(shroud.bounds, shroud.cutouts)
                .take(MAX_SHROUD_PIECES)
                .forEachIndexed { i, piece -> out.add(FrostTarget(FrostKey.Shroud(i), piece)) }
        }
        val windowCovers = out.map { it.rect }

        fun covered(rect: BoundingBox) = windowCovers.any { it.intersection(rect) >= INSIDE_SHARE * rect.area }
        scene.posts.forEachIndexed { i, post ->
            if (out.size < MAX_WINDOWS && !covered(post.bounds)) out.add(FrostTarget(FrostKey.Post(i), post.bounds))
        }
        for (patch in scene.patches.sortedByDescending { it.box.area }) {
            if (out.size >= MAX_WINDOWS) break
            if (!covered(patch.box)) out.add(FrostTarget(FrostKey.Person(patch.trackId), patch.box, personCornerPx))
        }
        return out
    }

    /**
     * [bounds] minus [holes], as rectangles, biggest first. Cut in bands at every hole edge, then
     * each band into the runs between holes.
     */
    fun pieces(
        bounds: BoundingBox,
        holes: List<BoundingBox>,
    ): List<BoundingBox> {
        val inside = holes.mapNotNull { OverlayLayout.intersect(it, bounds) }
        if (inside.isEmpty()) return listOf(bounds)
        val ys = (inside.flatMap { listOf(it.top, it.bottom) } + bounds.top + bounds.bottom).distinct().sorted()
        val out = ArrayList<BoundingBox>()
        for (i in 0 until ys.size - 1) {
            val top = ys[i]
            val bottom = ys[i + 1]
            if (bottom <= top) continue
            val blocked = inside.filter { it.top < bottom && it.bottom > top }.sortedBy { it.left }
            var x = bounds.left
            for (hole in blocked) {
                if (hole.left > x) out.add(BoundingBox(x, top, hole.left, bottom))
                x = maxOf(x, hole.right)
            }
            if (x < bounds.right) out.add(BoundingBox(x, top, bounds.right, bottom))
        }
        return merge(out).sortedByDescending { it.area }
    }

    /** Joins pieces stacked on each other with the same sides, so a band split by far-off holes stays whole. */
    private fun merge(pieces: List<BoundingBox>): List<BoundingBox> {
        val out = ArrayList<BoundingBox>()
        for (p in pieces.sortedWith(compareBy({ it.left }, { it.right }, { it.top }))) {
            val last = out.lastOrNull()
            if (last != null && last.left == p.left && last.right == p.right && last.bottom == p.top) {
                out[out.lastIndex] = BoundingBox(last.left, last.top, last.right, p.bottom)
            } else {
                out.add(p)
            }
        }
        return out
    }
}

/** What to do with one frosted window. [slot] names the window. */
internal sealed interface FrostOp {
    val slot: Int

    /** Show the window at [rect], or move it there. [rect] has whole pixels. */
    data class Place(
        override val slot: Int,
        val rect: BoundingBox,
        val cornerPx: Float,
        val radiusPx: Int,
    ) : FrostOp

    data class Hide(
        override val slot: Int,
    ) : FrostOp
}

/**
 * One plan. [glass]: for each frosted cover, the part where the blur is surely on screen. The overlay
 * draws the solid cover everywhere else. [retryAtMillis]: plan again then, even with no new scene.
 */
internal class FrostFrame(
    val ops: List<FrostOp>,
    val glass: Map<FrostKey, BoundingBox>,
    val retryAtMillis: Long?,
)

/**
 * Decision 0061: places a few frosted windows under the overlay, one per cover. Pure; the renderer
 * applies the ops and reports each window's frame with [confirm].
 *
 * The overlay draws every cover solid at once. A cover turns to glass only where its window's blur
 * is surely on screen: the window was placed there and its frame was drawn. While a window moves,
 * only the overlap of its old and new place counts. A cover that moves fast, as in a scroll, hides
 * its window and stays solid until it stops. So no frame leaves content uncovered.
 */
internal class FrostPlanner(
    private val maxWindows: Int = FrostTargets.MAX_WINDOWS,
) {
    private class Slot {
        var key: FrostKey? = null

        /** Where the window was asked to be; null while hidden. */
        var placed: BoundingBox? = null

        /** Where its blur is surely on screen; null until a frame there was drawn. */
        var confirmed: BoundingBox? = null
        var corner = 0f
        var radius = 0
        var opAt = Long.MIN_VALUE / 2
    }

    private class Seen(
        var rect: BoundingBox,
        var stillSince: Long,
    )

    private val slots = List(maxWindows) { Slot() }
    private val seen = HashMap<FrostKey, Seen>()

    /** Windows shown or asked to show now, for logs. */
    val windowsUp: Int get() = slots.count { it.placed != null }

    /** The blur radius of the current [plan]. */
    private var radius = 0

    /**
     * Plans for [targets] at [nowMillis], each window blurring with [radiusPx]. [available] false
     * (blur off, Android 11) hides every window: the covers stay solid.
     */
    fun plan(
        targets: List<FrostTarget>,
        available: Boolean,
        nowMillis: Long,
        radiusPx: Int = 0,
    ): FrostFrame {
        radius = radiusPx
        val ops = ArrayList<FrostOp>()
        if (!available) {
            for ((i, slot) in slots.withIndex()) {
                if (slot.placed != null) ops.add(FrostOp.Hide(i))
                slot.key = null
                slot.placed = null
                slot.confirmed = null
            }
            seen.clear()
            return FrostFrame(ops, emptyMap(), null)
        }
        val wanted = targets.take(maxWindows)
        val keys = wanted.mapTo(HashSet()) { it.key }
        seen.keys.retainAll(keys)
        for (t in wanted) {
            val s = seen[t.key]
            if (s == null) {
                // A new cover may get its window at once; only a cover that moves must settle first.
                seen[t.key] = Seen(t.rect, nowMillis - SETTLE_MILLIS)
            } else if (!same(s.rect, t.rect, stillPx(t.rect))) {
                s.rect = t.rect
                s.stillSince = nowMillis
            }
        }
        for (slot in slots) if (slot.key != null && slot.key !in keys) slot.key = null
        for (t in wanted) {
            if (slots.any { it.key == t.key }) continue
            slots.firstOrNull { it.key == null }?.key = t.key
        }
        val glass = HashMap<FrostKey, BoundingBox>()
        var retry: Long? = null
        for ((i, slot) in slots.withIndex()) {
            val t = wanted.firstOrNull { it.key == slot.key }
            if (t == null) {
                if (slot.placed != null) ops.add(FrostOp.Hide(i))
                slot.placed = null
                slot.confirmed = null
                continue
            }
            val rect = outward(t.rect)
            val placed = slot.placed
            val canAct = nowMillis - slot.opAt >= MIN_OP_INTERVAL_MILLIS
            val still = nowMillis - seen.getValue(t.key).stillSince >= SETTLE_MILLIS
            when {
                placed == null ->
                    if (still && canAct) {
                        place(slot, i, rect, t, nowMillis, ops)
                    } else {
                        // Both times are in the future here, so a retry never spins.
                        retry = earliest(retry, maxOf(seen.getValue(t.key).stillSince + SETTLE_MILLIS, slot.opAt + MIN_OP_INTERVAL_MILLIS))
                    }
                same(placed, rect, 1f) ->
                    if (slot.corner != t.cornerPx || slot.radius != radius) place(slot, i, placed, t, nowMillis, ops)
                placed.intersection(rect) < HIDE_OVERLAP * rect.area -> {
                    ops.add(FrostOp.Hide(i))
                    slot.placed = null
                    slot.confirmed = null
                    slot.opAt = nowMillis
                    retry = earliest(retry, nowMillis + SETTLE_MILLIS)
                }
                // A window still waiting for its frame moves after [confirm]; that plans again.
                slot.confirmed != placed -> Unit
                canAct -> place(slot, i, rect, t, nowMillis, ops)
                else -> retry = earliest(retry, slot.opAt + MIN_OP_INTERVAL_MILLIS)
            }
            val p = slot.placed
            val c = slot.confirmed
            if (p != null && c != null) {
                OverlayLayout.intersect(p, c)?.let { OverlayLayout.intersect(it, t.rect) }?.let { glass[t.key] = it }
            }
        }
        return FrostFrame(ops, glass, retry)
    }

    /** The window of [slot] drew a frame at [rect]: its blur is on screen there. False when it moved on since. */
    fun confirm(
        slot: Int,
        rect: BoundingBox,
    ): Boolean {
        val s = slots.getOrNull(slot) ?: return false
        if (s.placed != rect || s.confirmed == rect) return false
        s.confirmed = rect
        return true
    }

    /** Forgets every window, as after they were removed. */
    fun reset() {
        for (slot in slots) {
            slot.key = null
            slot.placed = null
            slot.confirmed = null
            slot.opAt = Long.MIN_VALUE / 2
        }
        seen.clear()
    }

    private fun place(
        slot: Slot,
        index: Int,
        rect: BoundingBox,
        t: FrostTarget,
        nowMillis: Long,
        ops: MutableList<FrostOp>,
    ) {
        ops.add(FrostOp.Place(index, rect, t.cornerPx, radius))
        // A new radius on the same place keeps the blur there; the place still counts as seen.
        if (slot.placed != rect) {
            if (slot.placed == null) slot.confirmed = null
            slot.placed = rect
        }
        slot.corner = t.cornerPx
        slot.radius = radius
        slot.opAt = nowMillis
    }

    private fun earliest(
        a: Long?,
        b: Long,
    ): Long = if (a == null) b else minOf(a, b)

    companion object {
        /** A cover must stay this long in one place before its window shows. */
        const val SETTLE_MILLIS = 120L

        /** At most one show or move per window in this time: each one is a call to the window manager. */
        const val MIN_OP_INTERVAL_MILLIS = 100L

        /** A cover that left this much of its window hides it instead of dragging it along. */
        const val HIDE_OVERLAP = 0.5f

        /** A cover moved when a side moved more than this share of its size, or 4 px. */
        private const val STILL_SHARE = 0.02f

        private fun stillPx(rect: BoundingBox): Float = maxOf(4f, STILL_SHARE * maxOf(rect.width, rect.height))

        private fun same(
            a: BoundingBox,
            b: BoundingBox,
            tolerance: Float,
        ): Boolean =
            abs(a.left - b.left) <= tolerance &&
                abs(a.top - b.top) <= tolerance &&
                abs(a.right - b.right) <= tolerance &&
                abs(a.bottom - b.bottom) <= tolerance

        /** Whole pixels, grown outward: the window always holds the whole cover. */
        fun outward(rect: BoundingBox): BoundingBox = BoundingBox(floor(rect.left), floor(rect.top), ceil(rect.right), ceil(rect.bottom))
    }
}

package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender

/**
 * Greedy IoU tracker (decision 0006). Each person keeps one id across frames,
 * so the classifier runs once per person, not once per frame.
 *
 * A track that leaves is remembered for [rememberLeftMillis] with its sticky votes. A new
 * track that overlaps it takes those votes over, so a person hidden for good stays hidden when the
 * detector finds them again as a new track (decision 0042).
 *
 * Deterministic: ties go to the older track, then to the earlier detection.
 * Allocation-light: tracks and match buffers are reused; only new tracks allocate.
 * Not thread-safe; call it from one thread.
 */
class Tracker(
    private val iouThreshold: Float = IOU_THRESHOLD,
    private val expireAfterMissedFrames: Int = EXPIRE_AFTER_MISSED_FRAMES,
    private val reclassifyAfterFrames: Int = RECLASSIFY_AFTER_FRAMES,
    private val lowConfidence: Float = HidePolicy.REVEAL_VOTE_CONFIDENCE,
    private val highConfidence: Float = HIGH_CONFIDENCE,
    private val rememberLeftMillis: Long = REMEMBER_LEFT_MILLIS,
    private val inheritIou: Float = INHERIT_IOU,
    /** Decision 0053: record agreeing heads on a track's first capture. False gives the 0042 rule alone. */
    private val agreeingHeads: Boolean = HidePolicy.AGREEING_HEADS_ON,
    /** Monotonic milliseconds. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    init {
        require(iouThreshold > 0f && iouThreshold <= 1f) { "iouThreshold must be in (0, 1]" }
        require(expireAfterMissedFrames >= 1) { "expireAfterMissedFrames must be at least 1" }
        require(reclassifyAfterFrames >= 1) { "reclassifyAfterFrames must be at least 1" }
        require(lowConfidence in 0f..1f) { "lowConfidence must be in [0, 1]" }
        require(highConfidence in lowConfidence..1f) { "highConfidence must be in [lowConfidence, 1]" }
        require(rememberLeftMillis >= 0L) { "rememberLeftMillis must not be negative" }
        require(inheritIou > 0f && inheritIou <= 1f) { "inheritIou must be in (0, 1]" }
    }

    /** A track that left. Tracks with an id of [firstNewId] or more may take over its sticky [votes]. */
    private class Gone(
        var box: BoundingBox,
        val votes: Votes,
        val firstNewId: Int,
        val untilMillis: Long,
    )

    private val live = ArrayList<Track>()
    private val gone = ArrayList<Gone>()
    private var trackMatched = BooleanArray(INITIAL_CAPACITY)
    private var detectionMatched = BooleanArray(INITIAL_CAPACITY)
    private var nextId = 1

    /** Live tracks in creation order. Tracks missed this frame stay until they expire. */
    val tracks: List<Track> get() = live

    /** Index of the last frame passed to [update], or -1 before the first. */
    var frame: Long = -1
        private set

    /** Feeds one frame of person boxes. Returns [tracks]. */
    fun update(detections: List<BoundingBox>): List<Track> {
        frame++
        if (gone.isNotEmpty()) {
            val now = clock()
            gone.removeAll { now > it.untilMillis }
        }
        prepareBuffers(live.size, detections.size)
        matchGreedy(detections)
        var kept = 0
        for (t in live.indices) {
            val track = live[t]
            if (!trackMatched[t]) track.missedFrames++
            if (track.missedFrames - track.followedFrames < expireAfterMissedFrames) live[kept++] = track else remember(track)
        }
        while (live.size > kept) live.removeAt(live.lastIndex)
        for (d in detections.indices) {
            if (!detectionMatched[d]) live.add(Track(nextId++, detections[d]))
        }
        for (track in live) {
            if (track.isVisible) track.nextIdWhenSeen = nextId
            if (gone.isNotEmpty()) inherit(track)
            track.needsClassification = needsClassification(track)
        }
        return live
    }

    /**
     * Stores a classifier result for [trackId]. Returns false if the track is gone. [agreement] is the
     * weaker of the face and body probabilities for [gender] when both gave it, else 0 (decision 0053).
     * [baby] is this capture's baby answer, null without one (decision 0062).
     */
    fun classify(
        trackId: Int,
        gender: Gender,
        confidence: Float,
        source: AnswerSource = AnswerSource.BODY,
        agreement: Float = 0f,
        baby: Boolean? = null,
    ): Boolean {
        require(confidence in 0f..1f) { "confidence out of range: $confidence" }
        require(agreement in 0f..1f) { "agreement out of range: $agreement" }
        val track = live.firstOrNull { it.id == trackId } ?: return false
        // Agreeing heads count on the track's first capture only (decision 0053).
        val agreed = if (agreeingHeads && track.classifiedAtFrame < 0) agreement else 0f
        // A second answer for the same capture is not a second vote (decision 0042).
        track.votes = track.votes.add(gender, confidence, newCapture = track.classifiedAtFrame != frame, agreement = agreed).addBaby(baby)
        track.gender = gender
        track.confidence = confidence
        track.source = source
        track.classifiedAtFrame = frame
        track.classifiedArea = track.box.area
        track.needsClassification = false
        return true
    }

    /** Drops every track and the memory of tracks that left, for example when the foreground app changes. Ids are never reused. */
    fun reset() {
        live.clear()
        gone.clear()
    }

    /**
     * The content moved by ([dx], [dy]) screen pixels since the last frame, for example a scroll
     * of known distance (decision 0039). Moves every track whose box center lies in [region]
     * (null: every track), and the remembered tracks that left (decision 0042). Then drops tracks
     * that are now mostly outside [visible] (null: none): a person scrolled off the screen is not
     * kept as if still there. A scroll back can bring them in again as a new track.
     */
    fun shift(
        dx: Float,
        dy: Float,
        region: BoundingBox?,
        visible: BoundingBox?,
    ) {
        if (dx != 0f || dy != 0f) {
            for (track in live) {
                if (region == null || region.containsCenterOf(track.box)) track.box = track.box.moved(dx, dy)
            }
            // A remembered box is often off the screen, outside the region: only its place across the
            // scroll counts. A vertical scroll moves it when its center lies between the region's sides.
            for (g in gone) {
                if (region == null || region.spans(g.box, dx, dy)) g.box = g.box.moved(dx, dy)
            }
        }
        if (visible != null) {
            removeTracks { it.box.area <= 0f || it.box.intersection(visible) / it.box.area < MIN_VISIBLE_SHARE }
        }
    }

    /**
     * The detector missed [track] in this frame, but their picture is at [box] (decision 0039, amended
     * 2026-12-22). Only while [Track.canFollow].
     */
    fun follow(
        track: Track,
        box: BoundingBox,
    ) {
        check(track.canFollow) { "cannot follow $track" }
        track.box = box
        track.followedFrames++
    }

    /**
     * Drops tracks missed in the last frame. Call it when the content moved by an unknown or large
     * distance: their boxes no longer show where the person is (decision 0039).
     */
    fun dropMissed() {
        removeTracks { it.missedFrames > 0 }
    }

    private inline fun removeTracks(drop: (Track) -> Boolean) {
        var kept = 0
        for (t in live.indices) {
            val track = live[t]
            if (drop(track)) remember(track) else live[kept++] = track
        }
        while (live.size > kept) live.removeAt(live.lastIndex)
    }

    /** Remembers a track that left, if any answer voted for a label (decision 0042). */
    private fun remember(track: Track) {
        val votes = track.votes
        // A baby's answers for a label hide nobody, so they must not hide who appears here next (decision 0062).
        if (rememberLeftMillis == 0L || votes.isBaby || !(votes.female || votes.male)) return
        if (gone.size == MAX_GONE) gone.removeAt(0)
        gone.add(Gone(track.box, votes, track.nextIdWhenSeen, clock() + rememberLeftMillis))
    }

    /** A track born after a person left, where they were, takes over their sticky votes. */
    private fun inherit(track: Track) {
        for (g in gone) {
            if (track.id >= g.firstNewId && (track.box.iou(g.box) >= inheritIou || track.box.mostlyInside(g.box))) {
                track.votes = track.votes.inherit(g.votes)
            }
        }
    }

    private fun matchGreedy(detections: List<BoundingBox>) {
        matchByOverlap(detections)
        matchContained(detections)
    }

    private fun matchByOverlap(detections: List<BoundingBox>) {
        while (true) {
            var bestTrack = -1
            var bestDetection = -1
            var bestIou = -1f
            for (t in live.indices) {
                if (trackMatched[t]) continue
                val box = live[t].box
                for (d in detections.indices) {
                    if (detectionMatched[d]) continue
                    val iou = box.iou(detections[d])
                    if (iou >= iouThreshold && iou > bestIou) {
                        bestIou = iou
                        bestTrack = t
                        bestDetection = d
                    }
                }
            }
            if (bestTrack < 0) return
            take(bestTrack, detections[bestDetection], bestDetection)
        }
    }

    /**
     * A box left over by [matchByOverlap] that lies mostly inside a track's box is that person, partly
     * gone (2026-12-20). A scroll took her head off the screen: the box of the rest is much smaller, so
     * its overlap is low. Without this she became a new person, checked again from her body alone.
     */
    private fun matchContained(detections: List<BoundingBox>) {
        for (d in detections.indices) {
            if (detectionMatched[d]) continue
            var best = -1
            var bestArea = Float.MAX_VALUE
            for (t in live.indices) {
                if (trackMatched[t]) continue
                val box = live[t].box
                if (detections[d].mostlyInside(box) && box.area < bestArea) {
                    best = t
                    bestArea = box.area
                }
            }
            if (best >= 0) take(best, detections[d], d)
        }
    }

    private fun take(
        t: Int,
        box: BoundingBox,
        d: Int,
    ) {
        trackMatched[t] = true
        detectionMatched[d] = true
        val track = live[t]
        track.box = box
        track.framesSeen++
        track.missedFrames = 0
        track.followedFrames = 0
    }

    private fun BoundingBox.mostlyInside(other: BoundingBox): Boolean = area > 0f && intersection(other) / area >= CONTAINED_SHARE

    private fun needsClassification(track: Track): Boolean {
        if (!track.isVisible) return false
        if (track.classifiedAtFrame < 0) return true
        // Until two sure answers agree, each new capture is asked for a vote (decision 0042). This also
        // checks a person shown on agreeing heads again (decision 0053).
        val votes = track.votes
        if (votes.sureFemale < HidePolicy.REVEAL_VOTES && votes.sureMale < HidePolicy.REVEAL_VOTES) return true
        if (track.confidence < lowConfidence) return true
        // A very different box (a much closer view, or another person) earns a new look.
        val ratio = track.box.area / track.classifiedArea.coerceAtLeast(1f)
        if (ratio >= RECLASSIFY_AREA_CHANGE || ratio <= 1f / RECLASSIFY_AREA_CHANGE) return true
        // Settled answers are not checked again while the box stays alike (decision 0039).
        if (track.confidence >= highConfidence) return false
        return frame - track.classifiedAtFrame >= reclassifyAfterFrames
    }

    private fun BoundingBox.moved(
        dx: Float,
        dy: Float,
    ) = BoundingBox(left + dx, top + dy, right + dx, bottom + dy)

    private fun BoundingBox.spans(
        box: BoundingBox,
        dx: Float,
        dy: Float,
    ): Boolean {
        val cx = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        return (dx != 0f || cx in left..right) && (dy != 0f || cy in top..bottom)
    }

    private fun BoundingBox.containsCenterOf(box: BoundingBox): Boolean {
        val cx = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        return cx >= left && cx <= right && cy >= top && cy <= bottom
    }

    private fun prepareBuffers(
        tracks: Int,
        detections: Int,
    ) {
        if (trackMatched.size < tracks) trackMatched = BooleanArray(tracks * 2)
        if (detectionMatched.size < detections) detectionMatched = BooleanArray(detections * 2)
        trackMatched.fill(false, 0, tracks)
        detectionMatched.fill(false, 0, detections)
    }

    companion object {
        /** Lowest IoU that links a box to an existing track. The usual SORT value. */
        const val IOU_THRESHOLD = 0.3f

        /** A track is dropped after this many frames in a row without a match: about 1 s at 3 fps. */
        const val EXPIRE_AFTER_MISSED_FRAMES = 3

        /** A missed person is followed by their picture for this many frames in a row at most: about 2 s at 3 fps. */
        const val MAX_FOLLOWED_FRAMES = 5

        /** A confident classification is refreshed after this many frames: about 3 s at 3 fps. */
        const val RECLASSIFY_AFTER_FRAMES = 9

        /** At or above this confidence, a track is classified again only when its box changes a lot. */
        const val HIGH_CONFIDENCE = 0.95f

        /** A box this many times larger or smaller than when it was classified is classified again. */
        const val RECLASSIFY_AREA_CHANGE = 1.5f

        /** A box with at least this share inside a track's box is that track's person, partly gone. */
        const val CONTAINED_SHARE = 0.8f

        /** After a shift, a track with less than this share of its box on screen is dropped. */
        const val MIN_VISIBLE_SHARE = 0.25f

        /**
         * A track that left is remembered this long (decision 0042). Time, not frames: a scroll away and
         * back took 16 captures in 5 s on the emulator.
         */
        const val REMEMBER_LEFT_MILLIS = 10_000L

        /** Lowest IoU that lets a new track take over the votes of a track that left. The same as [IOU_THRESHOLD]. */
        const val INHERIT_IOU = IOU_THRESHOLD

        /** Most tracks remembered after they left. The oldest goes first. */
        private const val MAX_GONE = 16

        private const val INITIAL_CAPACITY = 16
    }
}

package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender

/**
 * Greedy IoU tracker (decision 0006). Each person keeps one id across frames,
 * so the classifier runs once per person, not once per frame.
 *
 * Deterministic: ties go to the older track, then to the earlier detection.
 * Allocation-light: tracks and match buffers are reused; only new tracks allocate.
 * Not thread-safe; call it from one thread.
 */
class Tracker(
    private val iouThreshold: Float = IOU_THRESHOLD,
    private val expireAfterMissedFrames: Int = EXPIRE_AFTER_MISSED_FRAMES,
    private val reclassifyAfterFrames: Int = RECLASSIFY_AFTER_FRAMES,
    private val lowConfidence: Float = HidePolicy.REVEAL_CONFIDENCE,
    private val highConfidence: Float = HIGH_CONFIDENCE,
) {
    init {
        require(iouThreshold > 0f && iouThreshold <= 1f) { "iouThreshold must be in (0, 1]" }
        require(expireAfterMissedFrames >= 1) { "expireAfterMissedFrames must be at least 1" }
        require(reclassifyAfterFrames >= 1) { "reclassifyAfterFrames must be at least 1" }
        require(lowConfidence in 0f..1f) { "lowConfidence must be in [0, 1]" }
        require(highConfidence in lowConfidence..1f) { "highConfidence must be in [lowConfidence, 1]" }
    }

    private val live = ArrayList<Track>()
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
        prepareBuffers(live.size, detections.size)
        matchGreedy(detections)
        var kept = 0
        for (t in live.indices) {
            val track = live[t]
            if (!trackMatched[t]) track.missedFrames++
            if (track.missedFrames < expireAfterMissedFrames) live[kept++] = track
        }
        while (live.size > kept) live.removeAt(live.lastIndex)
        for (d in detections.indices) {
            if (!detectionMatched[d]) live.add(Track(nextId++, detections[d]))
        }
        for (track in live) track.needsClassification = needsClassification(track)
        return live
    }

    /** Stores a classifier result for [trackId]. Returns false if the track is gone. */
    fun classify(
        trackId: Int,
        gender: Gender,
        confidence: Float,
    ): Boolean {
        require(confidence in 0f..1f) { "confidence out of range: $confidence" }
        val track = live.firstOrNull { it.id == trackId } ?: return false
        track.gender = gender
        track.confidence = confidence
        track.classifiedAtFrame = frame
        track.classifiedArea = track.box.area
        track.needsClassification = false
        return true
    }

    /** Drops every track, for example when the foreground app changes. Ids are never reused. */
    fun reset() {
        live.clear()
    }

    /**
     * The content moved by ([dx], [dy]) screen pixels since the last frame, for example a scroll
     * of known distance (decision 0039). Moves every track whose box center lies in [region]
     * (null: every track). Then drops tracks that are now mostly outside [visible] (null: none):
     * a person scrolled off the screen is not kept as if still there.
     */
    fun shift(
        dx: Float,
        dy: Float,
        region: BoundingBox?,
        visible: BoundingBox?,
    ) {
        if (dx != 0f || dy != 0f) {
            for (track in live) {
                val b = track.box
                if (region == null ||
                    region.containsCenterOf(b)
                ) {
                    track.box = BoundingBox(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy)
                }
            }
        }
        if (visible != null) live.removeAll { it.box.area <= 0f || it.box.intersection(visible) / it.box.area < MIN_VISIBLE_SHARE }
    }

    /**
     * Drops tracks missed in the last frame. Call it when the content moved by an unknown or large
     * distance: their boxes no longer show where the person is (decision 0039).
     */
    fun dropMissed() {
        live.removeAll { it.missedFrames > 0 }
    }

    private fun matchGreedy(detections: List<BoundingBox>) {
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
            trackMatched[bestTrack] = true
            detectionMatched[bestDetection] = true
            val track = live[bestTrack]
            track.box = detections[bestDetection]
            track.framesSeen++
            track.missedFrames = 0
        }
    }

    private fun needsClassification(track: Track): Boolean {
        if (!track.isVisible) return false
        if (track.classifiedAtFrame < 0) return true
        if (track.confidence < lowConfidence) return true
        // A very different box (a much closer view, or another person) earns a new look.
        val ratio = track.box.area / track.classifiedArea.coerceAtLeast(1f)
        if (ratio >= RECLASSIFY_AREA_CHANGE || ratio <= 1f / RECLASSIFY_AREA_CHANGE) return true
        // Settled answers are not checked again while the box stays alike (decision 0039).
        if (track.confidence >= highConfidence) return false
        return frame - track.classifiedAtFrame >= reclassifyAfterFrames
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

        /** A confident classification is refreshed after this many frames: about 3 s at 3 fps. */
        const val RECLASSIFY_AFTER_FRAMES = 9

        /** At or above this confidence, a track is classified again only when its box changes a lot. */
        const val HIGH_CONFIDENCE = 0.95f

        /** A box this many times larger or smaller than when it was classified is classified again. */
        const val RECLASSIFY_AREA_CHANGE = 1.5f

        /** After a shift, a track with less than this share of its box on screen is dropped. */
        const val MIN_VISIBLE_SHARE = 0.25f

        private const val INITIAL_CAPACITY = 16
    }
}

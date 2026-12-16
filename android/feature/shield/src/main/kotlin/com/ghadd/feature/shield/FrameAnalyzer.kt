package com.ghadd.feature.shield

import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.HideDecision
import com.ghadd.core.policy.HidePolicy
import com.ghadd.core.policy.Tracker
import com.ghadd.core.policy.XShapeDetector

/** What the main thread asks of one frame. */
internal data class AnalysisRequest(
    val target: GenderTarget,
    val hideAllPeople: Boolean,
    val style: HideStyle,
    /** Changes when the app in front changes. A new epoch drops every track. */
    val epoch: Int,
    /**
     * Boxes our own overlay hides in this frame. Android 11 to 13 capture the overlay too, so the
     * people under it cannot be seen; their tracks are kept alive, not re-detected (decision 0029).
     */
    val held: List<BoundingBox> = emptyList(),
    /** Look for an unlabeled X close glyph in the frame's corners (decision 0014). */
    val findCloseGlyph: Boolean = false,
)

/**
 * One hidden person. [held] is true when the box came from [AnalysisRequest.held], not from the
 * detector. [settled] is true once the hide policy could have revealed them (seen in two frames).
 */
internal data class HiddenPerson(
    val trackId: Int,
    val box: BoundingBox,
    val held: Boolean,
    val blur: BlurPatch?,
    val settled: Boolean,
)

internal data class FrameAnalysis(
    val hidden: List<HiddenPerson>,
    /** People tracked in this frame, hidden or shown. */
    val people: Int,
    val closeGlyph: BoundingBox?,
    /** Where the time went (decision 0039). Nanoseconds. */
    val times: AnalysisTimes = AnalysisTimes(),
)

/** Stage times of one analysis, in nanoseconds. [finishedAtNanos] is `System.nanoTime()` at the end. */
internal class AnalysisTimes(
    val preprocessNanos: Long = 0L,
    val detectorNanos: Long = 0L,
    /** One entry per classified crop. */
    val classifierNanos: LongArray = LongArray(0),
    val finishedAtNanos: Long = 0L,
)

/**
 * The per-frame pipeline: detector, [Tracker], classifier for tracks that need it, then
 * [com.ghadd.core.policy.HidePolicy] (decisions 0006, 0012, 0021).
 * Runs on the inference thread only; not thread-safe.
 */
internal class FrameAnalyzer(
    private val detector: PersonDetector,
    private val classifier: GenderClassifier,
    private val tracker: Tracker = Tracker(),
) {
    private var epoch = Int.MIN_VALUE
    private val boxes = ArrayList<BoundingBox>()
    private var gray = IntArray(0)
    private var classifierNanos = LongArray(4)

    fun analyze(
        frame: PixelFrame,
        request: AnalysisRequest,
    ): FrameAnalysis {
        if (request.epoch != epoch) {
            tracker.reset()
            epoch = request.epoch
        }
        boxes.clear()
        boxes.addAll(request.held)
        val detectStart = System.nanoTime()
        val detections = detector.detect(frame)
        val detectNanos = System.nanoTime() - detectStart
        val preprocessNanos = detector.lastPreprocessNanos.coerceIn(0L, detectNanos)
        for (detection in detections) {
            // A person half-visible beside our own patch is the same person; the held box covers them.
            if (request.held.none { mostlyInside(detection.box, it) }) boxes.add(detection.box)
        }
        val tracks = tracker.update(boxes)
        val skipClassifier = request.hideAllPeople || request.target == GenderTarget.BOTH
        val hidden = ArrayList<HiddenPerson>()
        var classified = 0
        for (track in tracks) {
            val held = request.held.any { it === track.box }
            // A held crop shows our own patch, not the person: never classify it.
            if (!skipClassifier && !held && track.needsClassification) {
                val classifyStart = System.nanoTime()
                val result = classifier.classify(frame, track.box)
                if (classified == classifierNanos.size) classifierNanos = classifierNanos.copyOf(classified * 2 + 4)
                classifierNanos[classified++] = System.nanoTime() - classifyStart
                tracker.classify(track.id, result.gender, result.confidence.coerceIn(0f, 1f))
            }
            if (track.decide(request.target, request.hideAllPeople) == HideDecision.HIDE) {
                val blur = if (request.style == HideStyle.BLUR) Pixelator.pixelate(frame, track.box) else null
                val settled = track.framesSeen >= HidePolicy.MIN_FRAMES_TO_REVEAL
                hidden.add(HiddenPerson(track.id, track.box, held, blur, settled))
            }
        }
        val glyph = if (request.findCloseGlyph) findCloseGlyph(frame) else null
        val times = AnalysisTimes(preprocessNanos, detectNanos - preprocessNanos, classifierNanos.copyOf(classified), System.nanoTime())
        return FrameAnalysis(hidden, tracks.size, glyph, times)
    }

    /** Checks squares at the four corners for an X glyph. Returns its screen box, or null. */
    private fun findCloseGlyph(frame: PixelFrame): BoundingBox? {
        val side = (minOf(frame.width, frame.height) * CORNER_SHARE).toInt()
        if (side < XShapeDetector.MIN_SIDE) return null
        val size = side.coerceAtMost(XShapeDetector.MAX_SIDE)
        if (gray.size != size * size) gray = IntArray(size * size)
        val step = size / 2
        val lefts = intArrayOf(0, step, frame.width - size - step, frame.width - size)
        val tops = intArrayOf(0, step, frame.height - size - step, frame.height - size)
        // Top corners first: most close buttons sit there.
        for (y in tops) {
            for (x in lefts) {
                if (x < 0 || y < 0 || x + size > frame.width || y + size > frame.height) continue
                for (row in 0 until size) for (col in 0 until size) gray[row * size + col] = frame.gray(x + col, y + row)
                if (XShapeDetector.isXShape(gray, size, size)) {
                    return BoundingBox(
                        frame.toScreenX(x.toFloat()),
                        frame.toScreenY(y.toFloat()),
                        frame.toScreenX((x + size).toFloat()),
                        frame.toScreenY((y + size).toFloat()),
                    )
                }
            }
        }
        return null
    }

    private fun mostlyInside(
        inner: BoundingBox,
        outer: BoundingBox,
    ): Boolean = inner.area > 0f && inner.intersection(outer) / inner.area >= HELD_OVERLAP

    companion object {
        /** A detection this much inside a held box belongs to it. */
        const val HELD_OVERLAP = 0.6f

        /** Corner squares for the X glyph check, as a share of the frame's shorter side. */
        const val CORNER_SHARE = 0.12f
    }
}

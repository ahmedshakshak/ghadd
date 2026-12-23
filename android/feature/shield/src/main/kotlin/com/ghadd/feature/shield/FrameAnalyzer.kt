package com.ghadd.feature.shield

import com.ghadd.core.detection.BabyScore
import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.BiggestPeople
import com.ghadd.core.policy.HideDecision
import com.ghadd.core.policy.HidePolicy
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.Track
import com.ghadd.core.policy.Tracker
import kotlin.math.min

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
    /** Look for an unlabeled X close glyph in the frame's corners (decision 0014, item 27). */
    val findCloseGlyph: Boolean = false,
    /** How the content moved since the last analyzed frame (decision 0039). */
    val motion: FrameMotion = FrameMotion.NONE,
    /** The user's sticky-hide threshold, [com.ghadd.core.model.FilterSettings.hideThreshold] (decision 0044). */
    val hideThreshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
    /** Developer view: also return a [DetectionMark] per person ([com.ghadd.core.model.FilterSettings.showDetections]). */
    val marks: Boolean = false,
    /** Debug reports (decision 0046): also return the detections and a [TrackLog] per person. */
    val record: Boolean = false,
    /**
     * Item 24: measure how the content in this view (screen pixels) moved since the last analyzed
     * frame ([FrameAnalysis.shift]). Null: do not. A scroll whose distance is unknown then counts as
     * known when the frames say it clearly.
     */
    val shiftRegion: BoundingBox? = null,
    /** Item 27: screen pixels per dp. The corner X search measures in dp. */
    val density: Float = 1f,
    /**
     * Decision 0059: check only people mostly inside these boxes, in screen pixels: the frames of
     * Sponsored posts with Hide people while scrolling off. People outside are not classified or
     * hidden. Null: everyone.
     */
    val region: List<BoundingBox>? = null,
    /** Decision 0053: false shows a person not decided yet while checked ([FilterSettings.safetyCheckFirstEffective]). */
    val safetyCheckFirst: Boolean = true,
    /**
     * Decision 0053, amended 2026-12-22: the risky moments on screen, in screen pixels: the whole
     * screen for an ad or the start of a Reel, or the Sponsored posts. A person mostly inside who is
     * not decided yet stays covered until decided, also with [safetyCheckFirst] off.
     */
    val risky: List<BoundingBox> = emptyList(),
    /**
     * Decision 0055: light mode. Only the [BiggestPeople] on screen are checked, on the face path
     * alone ([GenderClassifier.classifyFaceOnly]). The rest are never classified.
     */
    val light: Boolean = false,
    /** Decision 0055: in light mode, true covers the rest ([FilterSettings.coverRestEffective]). */
    val coverRest: Boolean = true,
    /** Decision 0061: how strong the blur of [HideStyle.BLUR] people is. */
    val blur: BlurSpec = BlurSpec.of(BlurStrength.DEFAULT, density),
    /**
     * Decision 0061: covers our overlay drew in this frame, in screen pixels (Android 11 to 13). A
     * person whose box touches one gets no new blur: it would show our own cover.
     */
    val drawn: List<BoundingBox> = emptyList(),
    /** Rule 2 (decision 0039, 2026-12-21 tuning): the screen, to mark giant weak boxes. Null: the frame's bounds. */
    val screen: BoundingBox? = null,
)

/** Debug reports (decision 0046): one tracked person in one frame, hidden or shown. Screen pixels. */
internal class TrackLog(
    val id: Int,
    val box: BoundingBox,
    val held: Boolean,
    val confirmed: Boolean,
    val framesSeen: Int,
    /** The track's last answer, from this frame or an earlier one. */
    val gender: Gender,
    val confidence: Float,
    val source: AnswerSource,
    /** As in the debug log: "F1@97 M0". */
    val votes: String,
    val rule: HideRule,
    /** This frame's classifier call, or null when the person was not classified now. */
    val answer: AnswerLog?,
)

/** One classifier call (decision 0043): the answer, its source, and the parts of the face path. */
internal class AnswerLog(
    val result: GenderResult,
    val source: AnswerSource,
    /** The body head's answer. Null without the face path (then [result] is the body answer), or when [bodySkipped]. */
    val body: GenderResult?,
    /** The best face in the top of the person box, usable or not. */
    val face: FaceDetection?,
    /** The face head's answer; null when no usable face was found. */
    val faceGender: GenderResult?,
    val nanos: Long,
    /** True when a sure face answer for the target stopped early: the body head did not run (decision 0043). */
    val bodySkipped: Boolean = false,
    /** Decision 0062: true for a baby, false for a usable face that is not surely one, else null. */
    val baby: Boolean? = null,
    val babyScore: BabyScore? = null,
) {
    val facePath: Boolean get() = body != null || bodySkipped
}

/**
 * One hidden person. [held] is true when the box came from [AnalysisRequest.held], not from the
 * detector. [rule] says why they are hidden. [settled] is true once the hide policy could have
 * revealed them (seen in as many frames as a reveal needs votes).
 * [confirmed] is false for a person the detector missed in this frame on a still screen: their box
 * is where the last frame saw them. Kept for one frame, so a detector flicker shows nothing.
 */
internal data class HiddenPerson(
    val trackId: Int,
    val box: BoundingBox,
    val held: Boolean,
    /** Decision 0061: the blur of the person's region, cut from this frame. */
    val blur: PlacedBlur?,
    val rule: HideRule,
    val settled: Boolean,
    val confirmed: Boolean = true,
    /**
     * Decision 0039, amended 2026-12-21: the last usable face the face path found for this person,
     * placed on [box] as it sat in its box then. Null: none yet. Limits the cover.
     */
    val face: BoundingBox? = null,
    /** Rule 2 (2026-12-21 tuning): this frame's box is giant and weak ([GiantBoxes]). Spread over pictures, it gets no cover. */
    val giantWeak: Boolean = false,
)

internal data class FrameAnalysis(
    val hidden: List<HiddenPerson>,
    /** People tracked in this frame, hidden or shown. */
    val people: Int,
    /** Item 27: the X search over the corners; null when it was not asked for or the frame shows our overlay. */
    val glyphs: GlyphSearch?,
    /** Where the time went (decision 0039). Nanoseconds. */
    val times: AnalysisTimes = AnalysisTimes(),
    /** People the detector found in this frame, before tracking. */
    val detected: Int = 0,
    /** Shown people with their votes, for debug logs: "id votes". */
    val shown: List<String> = emptyList(),
    /** Answers the classifier gave in this frame, for debug logs: "id gender confidence% votes". */
    val answers: List<String> = emptyList(),
    /** Developer view: every person drawn this frame, hidden or shown. Empty unless [AnalysisRequest.marks]. */
    val marks: List<DetectionMark> = emptyList(),
    /** Debug reports: what the detector found. Empty unless [AnalysisRequest.record]. */
    val detections: List<Detection> = emptyList(),
    /** Debug reports: every person hidden or shown this frame. Empty unless [AnalysisRequest.record]. */
    val tracks: List<TrackLog> = emptyList(),
    /** Item 24: the content's move since the last analyzed frame, from the frames. Null unless asked and measurable. */
    val shift: ImageShift? = null,
    /** Decision 0060: the rule of each shown person, so an ad peek can tell people still being checked. */
    val shownRules: List<HideRule> = emptyList(),
) {
    /** The button area of the best X found in a corner, screen pixels. */
    val closeGlyph: BoundingBox? get() = glyphs?.best
}

/** Stage times of one analysis, in nanoseconds. [finishedAtNanos] is `System.nanoTime()` at the end. */
internal class AnalysisTimes(
    val preprocessNanos: Long = 0L,
    val detectorNanos: Long = 0L,
    /** One entry per classified crop. */
    val classifierNanos: LongArray = LongArray(0),
    val finishedAtNanos: Long = 0L,
    /** Decision 0061: the blurs of hidden people. */
    val blurNanos: Long = 0L,
)

/**
 * The per-frame pipeline: detector, [Tracker], classifier for tracks that need it, then
 * [com.ghadd.core.policy.HidePolicy] (decisions 0006, 0012, 0021, 0042, 0044, 0053, 0055).
 * Runs on the inference thread only; not thread-safe.
 */
internal class FrameAnalyzer(
    private val detector: PersonDetector,
    private var classifier: GenderClassifier,
    private val tracker: Tracker = Tracker(),
) {
    /**
     * Decision 0057: later frames use [next], for example the gender model on the graphics chip.
     * Tracks and their votes stay. Call it on the inference thread, like [analyze]: then no frame
     * is in the middle of the old classifier, and the caller may close it.
     */
    fun useClassifier(next: GenderClassifier) {
        classifier = next
    }

    private var epoch = Int.MIN_VALUE
    private val boxes = ArrayList<BoundingBox>()
    private val corners = CornerGlyphSearch()
    private var classifierNanos = LongArray(4)
    private val sameFrames = FrameMemory()

    /** Where each track was in the frame before, by track id. */
    private val placedBefore = HashMap<Int, BoundingBox>()
    private var lastDetections: List<Detection> = emptyList()

    /** 2026-12-21: each track's last usable face, as shares of its box then: left, top, right, bottom. */
    private val faces = HashMap<Int, FloatArray>()

    /** Decision 0053, amended 2026-12-22: tracks a risky moment covered. They stay covered until decided, also after it. */
    private val riskyTracks = HashSet<Int>()

    fun analyze(
        frame: PixelFrame,
        request: AnalysisRequest,
    ): FrameAnalysis {
        if (request.epoch != epoch) {
            tracker.reset()
            epoch = request.epoch
            sameFrames.forget()
            faces.clear()
            riskyTracks.clear()
        }
        // A frame identical to the last one gives the same detections and crops: skip the models.
        val unchanged = sameFrames.matchesLast(frame)
        // Item 24: the frames measure a scroll the app reported without a distance.
        val shift = request.shiftRegion?.let(sameFrames::shift)
        // Follow the content (decision 0039): known scrolls move the tracks; a box that can no
        // longer be placed is dropped instead of being kept where the person used to be.
        val visible = frame.screenBounds
        val motion =
            if (!request.motion.known && shift != null && shift.confident) {
                FrameMotion(shift.dx, shift.dy, request.motion.region)
            } else {
                request.motion
            }
        val placeable = motion.placeable(visible)
        placedBefore.clear()
        for (track in tracker.tracks) placedBefore[track.id] = track.box
        if (!motion.isNone) {
            tracker.shift(if (motion.known) motion.dx else 0f, if (motion.known) motion.dy else 0f, motion.region, visible)
            if (!placeable) tracker.dropMissed()
        }
        boxes.clear()
        boxes.addAll(request.held)
        val detectStart = System.nanoTime()
        val detections = if (unchanged) lastDetections else detector.detect(frame)
        val detectNanos = if (unchanged) 0L else System.nanoTime() - detectStart
        val preprocessNanos = if (unchanged) 0L else detector.lastPreprocessNanos.coerceIn(0L, detectNanos)
        lastDetections = detections
        val screen = request.screen ?: visible
        // Rule 2: weak boxes over most of the screen. They are tracked; a split over pictures skips their cover.
        val giantWeak = detections.filter { GiantBoxes.isGiantWeak(it, screen) }.map { it.box }
        for (detection in detections) {
            // A person half-visible beside our own patch is the same person; the held box covers them.
            if (request.held.none { mostlyInside(detection.box, it) }) boxes.add(detection.box)
        }
        val tracks = tracker.update(boxes)
        if (placeable) followMissed(tracks, motion)
        val skipClassifier = request.hideAllPeople || request.target == GenderTarget.BOTH
        val stopOn = targetLabel(request.target)
        // Decision 0055: light mode checks only the biggest people this frame shows. Ranked again each capture.
        val checked =
            if (request.light && !skipClassifier) {
                BiggestPeople.ids(tracks.filter { onScreen(it, motion) && inRegion(it.box, request.region) })
            } else {
                null
            }
        val hidden = ArrayList<HiddenPerson>()
        val shown = ArrayList<String>(0)
        val shownRules = ArrayList<HideRule>(0)
        val answers = ArrayList<String>(0)
        val marks = ArrayList<DetectionMark>(0)
        val logs = ArrayList<TrackLog>(0)
        var classified = 0
        var blurNanos = 0L
        for (track in tracks) {
            // Decision 0059: a person outside the Sponsored posts is not checked.
            if (!inRegion(track.box, request.region)) continue
            val held = request.held.any { it === track.box }
            val rest = checked != null && track.id !in checked
            var answer: AnswerLog? = null
            // A held crop shows our own patch, not the person: never classify it. The same pixels give
            // the same answer, which is not a new vote. A person hidden for good needs no more answers.
            // Light mode never classifies the rest. A baby is shown in spite of a target answer, so their
            // checks go on (decision 0062).
            if (!skipClassifier &&
                !rest &&
                !held &&
                track.needsClassification &&
                !(unchanged && track.classifiedAtFrame >= 0) &&
                (track.votes.isBaby || !HidePolicy.targetVoted(track.votes, request.target, request.hideThreshold))
            ) {
                val classifyStart = System.nanoTime()
                // Decision 0055: light mode runs the face path alone.
                val box = track.box
                val result = if (request.light) classifier.classifyFaceOnly(frame, box, stopOn) else classifier.classify(frame, box, stopOn)
                val nanos = System.nanoTime() - classifyStart
                if (classified == classifierNanos.size) classifierNanos = classifierNanos.copyOf(classified * 2 + 4)
                classifierNanos[classified++] = nanos
                val source = sourceOf(result)
                tracker.classify(track.id, result.gender, result.confidence.coerceIn(0f, 1f), source, agreement(result), babyAnswer())
                rememberFace(track.id, box)
                if (request.record) answer = answerLog(result, source, nanos)
                answers.add("${track.id} ${track.gender} ${(track.confidence * 100).toInt()}% ${track.source.label} ${track.votes}")
            }
            // A person missed in this frame keeps their cover where their picture is now ([followMissed]),
            // or once while the pixels under it stayed the same. Scroll events alone would put it in
            // the wrong place: they lag the pixels.
            val confirmed = track.isVisible
            if (!onScreen(track, motion)) continue
            if (inRegion(track.box, request.risky)) riskyTracks.add(track.id)
            val rule =
                track.rule(
                    request.target,
                    request.hideAllPeople,
                    request.hideThreshold,
                    request.safetyCheckFirst || track.id in riskyTracks,
                    rest,
                    request.coverRest,
                    request.light,
                )
            val hide = rule.decision == HideDecision.HIDE
            if (hide) {
                val blur =
                    if (request.style == HideStyle.BLUR && request.drawn.none { it.intersection(track.box) > 0f }) {
                        val blurStart = System.nanoTime()
                        OverlayLayout.patchRect(track.box, frame.screenBounds)?.let { CoverBlur.blur(frame, it, request.blur) }.also {
                            blurNanos += System.nanoTime() - blurStart
                        }
                    } else {
                        null
                    }
                val settled = track.framesSeen >= HidePolicy.REVEAL_VOTES
                val giant = confirmed && !held && track.box in giantWeak
                hidden.add(HiddenPerson(track.id, track.box, held, blur, rule, settled, confirmed, faceOn(track.id, track.box), giant))
            } else {
                shown.add("${track.id} ${track.votes}")
                shownRules.add(rule)
            }
            if (request.marks) {
                marks.add(DetectionMark(track.box, DetectionLabel.text(track.gender, track.confidence, track.source), shown = !hide))
            }
            if (request.record) {
                logs.add(
                    TrackLog(
                        track.id,
                        track.box,
                        held,
                        confirmed,
                        track.framesSeen,
                        track.gender,
                        track.confidence,
                        track.source,
                        track.votes.toString(),
                        rule,
                        answer,
                    ),
                )
            }
        }
        if (faces.isNotEmpty() || riskyTracks.isNotEmpty()) {
            val ids = tracks.mapTo(HashSet()) { it.id }
            faces.keys.retainAll(ids)
            riskyTracks.retainAll(ids)
        }
        // Android 11 to 13 frames show our own cover in the corners: nothing to find there.
        val glyph = if (request.findCloseGlyph && !frame.includesOverlay) corners.search(frame, request.density) else null
        val times =
            AnalysisTimes(preprocessNanos, detectNanos - preprocessNanos, classifierNanos.copyOf(classified), System.nanoTime(), blurNanos)
        return FrameAnalysis(
            hidden,
            tracks.size,
            glyph,
            times,
            detections.size,
            shown,
            answers,
            marks,
            if (request.record) detections else emptyList(),
            logs,
            shift,
            shownRules,
        )
    }

    /** 2026-12-21: keeps the usable face of the last classifier call on [box], as shares of the box. */
    private fun rememberFace(
        trackId: Int,
        box: BoundingBox,
    ) {
        val answer = (classifier as? FaceAwareGenderClassifier)?.last ?: return
        val face = answer.face?.box
        if (answer.faceGender == null || face == null || box.width <= 0f || box.height <= 0f) return
        faces[trackId] =
            floatArrayOf(
                (face.left - box.left) / box.width,
                (face.top - box.top) / box.height,
                (face.right - box.left) / box.width,
                (face.bottom - box.top) / box.height,
            )
    }

    /** 2026-12-21: the track's last usable face, placed on its [box] now. It scales and moves with the box. */
    private fun faceOn(
        trackId: Int,
        box: BoundingBox,
    ): BoundingBox? {
        val f = faces[trackId] ?: return null
        return BoundingBox(
            box.left + f[0] * box.width,
            box.top + f[1] * box.height,
            box.left + f[2] * box.width,
            box.top + f[3] * box.height,
        )
    }

    /**
     * The detector loses small or far people now and then while a list scrolls, and each miss
     * uncovered them for a moment (Ahmed's report, 2026-12-22). A person missed after a move keeps
     * their track where their picture is now. The picture decides, not the scroll events: those were
     * off by up to 380 px in that report.
     */
    private fun followMissed(
        tracks: List<Track>,
        motion: FrameMotion,
    ) {
        for (track in tracks) {
            if (!track.canFollow) continue
            val before = placedBefore[track.id] ?: continue
            val now = sameFrames.follow(before, motion) ?: continue
            // Nothing moved: the rule for a still screen decides ([onScreen]).
            if (motion.isNone && now == before && track.followedFrames == 0) continue
            // Found there as somebody else: that track covers or shows them.
            if (tracks.any { it.isVisible && it.box.iou(now) >= Tracker.IOU_THRESHOLD }) continue
            tracker.follow(track, now)
        }
    }

    /**
     * Seen in this frame, followed by their picture, or missed once on a still screen: the track keeps
     * its place on screen for one frame.
     */
    private fun onScreen(
        track: Track,
        motion: FrameMotion,
    ): Boolean = track.isVisible || track.isFollowed || (motion.isNone && track.missedFrames == 1 && sameFrames.regionStill(track.box))

    /** Decision 0059: [box] lies mostly inside one of [region]'s boxes, or there is no region. */
    private fun inRegion(
        box: BoundingBox,
        region: List<BoundingBox>?,
    ): Boolean = region == null || region.any { box.area > 0f && box.intersection(it) / box.area >= REGION_OVERLAP }

    /**
     * Where [result] came from (decision 0043). With the face path, [FaceAwareGenderClassifier.last]
     * holds the body and face answers of this call; a plain classifier is the body head.
     */
    private fun sourceOf(result: GenderResult): AnswerSource {
        val detail = (classifier as? FaceAwareGenderClassifier)?.last ?: return AnswerSource.BODY
        val face = detail.faceGender ?: return AnswerSource.BODY
        val body = detail.body?.gender ?: Gender.UNKNOWN
        return when {
            result.gender == Gender.UNKNOWN ->
                if (face.gender != Gender.UNKNOWN && body != Gender.UNKNOWN) AnswerSource.CONFLICT else AnswerSource.BODY
            result == face -> AnswerSource.FACE
            else -> AnswerSource.BODY
        }
    }

    /**
     * Decision 0053: the weaker of the face and body answers when a usable face and the body both
     * give [result]'s label; else 0. A plain classifier has no face, and a skipped body no answer, so 0.
     */
    private fun agreement(result: GenderResult): Float {
        val detail = (classifier as? FaceAwareGenderClassifier)?.last ?: return 0f
        val face = detail.faceGender ?: return 0f
        val body = detail.body ?: return 0f
        if (result.gender == Gender.UNKNOWN || face.gender != result.gender || body.gender != result.gender) return 0f
        return min(face.confidence, body.confidence).coerceIn(0f, 1f)
    }

    /** Decision 0062: this call's baby answer. Null without the face path or a usable face. */
    private fun babyAnswer(): Boolean? = (classifier as? FaceAwareGenderClassifier)?.last?.baby

    private fun answerLog(
        result: GenderResult,
        source: AnswerSource,
        nanos: Long,
    ): AnswerLog {
        val detail = (classifier as? FaceAwareGenderClassifier)?.last
        return AnswerLog(
            result,
            source,
            detail?.body,
            detail?.face,
            detail?.faceGender,
            nanos,
            detail?.bodySkipped == true,
            detail?.baby,
            detail?.babyScore,
        )
    }

    /** The label that hides a person for [target]: a sure face answer for it skips the body head (decision 0043). */
    private fun targetLabel(target: GenderTarget): Gender? =
        when (target) {
            GenderTarget.WOMEN -> Gender.FEMALE
            GenderTarget.MEN -> Gender.MALE
            GenderTarget.BOTH -> null
        }

    private fun mostlyInside(
        inner: BoundingBox,
        outer: BoundingBox,
    ): Boolean = inner.area > 0f && inner.intersection(outer) / inner.area >= HELD_OVERLAP

    companion object {
        /** A detection this much inside a held box belongs to it. */
        const val HELD_OVERLAP = 0.6f

        /** Decision 0059: a person at least this much inside a Sponsored post's frame is in the post. */
        const val REGION_OVERLAP = 0.5f
    }
}

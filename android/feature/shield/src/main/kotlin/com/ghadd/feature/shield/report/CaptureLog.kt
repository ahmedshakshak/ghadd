package com.ghadd.feature.shield.report

import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.HideRule
import com.ghadd.core.policy.RiskAssessment
import com.ghadd.core.policy.SpecialCase
import com.ghadd.feature.shield.AnswerLog
import com.ghadd.feature.shield.ClipNote
import com.ghadd.feature.shield.ClipSource
import com.ghadd.feature.shield.FrameAnalysis
import com.ghadd.feature.shield.ShroudReason
import com.ghadd.feature.shield.TrackLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.util.Locale
import kotlin.math.roundToInt

/** What the controller knows about one checked capture, for debug reports (decision 0046). */
internal class CaptureEntry(
    val packageName: String?,
    val screen: BoundingBox,
    val frameWidth: Int,
    val frameHeight: Int,
    val screenScale: Float,
    /** Android 11 to 13: the capture shows our own overlay. */
    val includesOverlay: Boolean,
    /** Android 14+: only the app window was captured. */
    val windowCapture: Boolean,
    val target: GenderTarget,
    val hideAllPeople: Boolean,
    val sensitivity: Float,
    val mode: ShieldMode,
    val analysis: FrameAnalysis,
    /** Smart Strict risk, or null without ad rules. */
    val risk: RiskAssessment?,
    /** The shroud over the window when the capture started, if any. */
    val shroudAtCapture: ShroudReason?,
    /** The shroud over the window after this check, if any. */
    val shroud: ShroudReason?,
    val heldBoxes: Int,
    val motion: String,
    val captureToResultMillis: Long,
    /** Item 16: covers that follow a view, after this check. */
    val anchoredCovers: Int = 0,
    /** Item 16: veils over scrolled content no check has seen, after this check. */
    val veils: Int = 0,
    /** Item 24: how covers follow the scroll: the frame shift, the velocity, views not found. Empty when nothing to say. */
    val follow: String = "",
    /** Decision 0053: Safety check first as the shield ran it. */
    val safetyCheckFirst: Boolean = true,
    /** Decision 0055: light mode was on for this capture. */
    val lightMode: Boolean = false,
    /** Decision 0055: "Cover the rest" as the shield ran it. */
    val coverRest: Boolean = true,
    /** Decision 0055: one run of the gender model in use, in ms. Null: not measured. */
    val genderModelMillis: Long? = null,
    /** Decision 0057: the gender model for the graphics chip was in use for this capture. */
    val gpuGenderModel: Boolean = false,
    /** Decision 0059: Hide people while scrolling was off, and this special case started the capture. Null: the switch was on. */
    val specialCase: SpecialCase? = null,
    /** Decision 0060: the ad peek that took this frame on Android 11 to 13. Null: a normal capture. */
    val peek: PeekLog? = null,
    /** Decision 0039, amended 2026-12-21: how each hidden person's cover was limited after this check, by track id. */
    val clips: Map<Int, ClipNote> = emptyMap(),
)

/** Builds the log line of one capture: JSON for the report, a short line for logcat. Pure. */
internal object CaptureLog {
    fun json(
        entry: CaptureEntry,
        timeMillis: Long,
        backend: String,
    ): JsonObject =
        buildJsonObject {
            put("time", Instant.ofEpochMilli(timeMillis).toString())
            put("timeMillis", timeMillis)
            put("app", entry.packageName)
            put("screen", box(entry.screen))
            putJsonObject("frame") {
                put("width", entry.frameWidth)
                put("height", entry.frameHeight)
                put("screenPixelsPerFramePixel", round(entry.screenScale))
                put("windowCapture", entry.windowCapture)
                put("includesOverlay", entry.includesOverlay)
            }
            putJsonObject("settings") {
                put("target", entry.target.name)
                put("hideAllPeople", entry.hideAllPeople)
                put("sensitivity", round(entry.sensitivity))
                put("mode", entry.mode.name)
                put("safetyCheckFirst", entry.safetyCheckFirst)
                put("lightMode", entry.lightMode)
                put("coverRest", entry.coverRest)
            }
            putJsonObject("risk") {
                put("level", entry.risk?.level?.name)
                put("reason", entry.risk?.reason?.name)
            }
            put("shroudAtCapture", entry.shroudAtCapture?.name)
            put("shroud", entry.shroud?.name)
            put("heldBoxes", entry.heldBoxes)
            put("motion", entry.motion)
            put("anchoredCovers", entry.anchoredCovers)
            put("veils", entry.veils)
            put("follow", entry.follow)
            putJsonArray("detections") {
                for (d in entry.analysis.detections) {
                    add(
                        buildJsonObject {
                            put("box", box(d.box))
                            put("score", round(d.score))
                        },
                    )
                }
            }
            // Rule 2 (2026-12-21 tuning): giant weak boxes over several pictures, drawn with no cover.
            put("giantWeakSkipped", entry.clips.values.count { it.source == ClipSource.SKIPPED })
            putJsonArray("people") { for (t in entry.analysis.tracks) add(person(t, entry.clips[t.id])) }
            putJsonObject("times") {
                val times = entry.analysis.times
                put("captureToResultMs", entry.captureToResultMillis)
                put("preprocessMs", millis(times.preprocessNanos))
                put("detectorMs", millis(times.detectorNanos))
                put("classifierMs", JsonArray(times.classifierNanos.map { JsonPrimitive(millis(it)) }))
            }
            put("backend", backend)
            put("genderModelMs", entry.genderModelMillis)
            put("genderModel", if (entry.gpuGenderModel) GenderModelStatus.GPU else GenderModelStatus.DEFAULT)
            put("specialCase", entry.specialCase?.label)
            put("adPeek", entry.peek?.json() ?: JsonNull)
        }

    /** One line for logcat (tag `GhaddDebug`): the app, then each person's decision, rule and answer. */
    fun summary(entry: CaptureEntry): String {
        val people =
            entry.analysis.tracks.joinToString("; ") { t ->
                val answer = t.answer?.let { " now ${answerText(it)}" }.orEmpty()
                "#${t.id} ${t.rule.decision} ${t.rule}$answer votes ${t.votes}${if (t.held) " held" else ""}"
            }
        val risk = entry.risk?.let { "${it.level} ${it.reason}" } ?: "none"
        return "capture ${entry.packageName} detected ${entry.analysis.detections.size} people ${entry.analysis.tracks.size}" +
            (if (entry.lightMode) " light" else "") +
            (if (entry.gpuGenderModel) " gender-gpu" else "") +
            (entry.specialCase?.let { " people_off ${it.label}" } ?: "") +
            (if (people.isEmpty()) "" else ": $people") +
            " | risk $risk shroud ${shroudText(entry)}" +
            (if (entry.anchoredCovers > 0 || entry.veils > 0) " | anchored ${entry.anchoredCovers} veils ${entry.veils}" else "") +
            (if (entry.follow.isNotEmpty()) " | follow ${entry.follow}" else "") +
            (entry.peek?.let { " | ${it.line()}" } ?: "") +
            skippedText(entry) +
            clippedText(entry) +
            trimmedText(entry) +
            " | ${entry.captureToResultMillis} ms"
    }

    /**
     * " | clipped #98 media 66%, #12 split 2 40%": covers a photo or video view or a face limited, the
     * parts of a split, and the share of the area kept.
     */
    private fun clippedText(entry: CaptureEntry): String {
        val clipped =
            entry.clips.entries
                .filter { it.value.source != ClipSource.NONE && it.value.source != ClipSource.SKIPPED }
                .sortedBy { it.key }
        if (clipped.isEmpty()) return ""
        return " | clipped " +
            clipped.joinToString(", ") { (id, c) ->
                val parts = if (c.source == ClipSource.SPLIT) " ${c.parts}" else ""
                "#$id ${c.source.label}$parts ${if (c.before > 0f) (c.after * 100f / c.before).roundToInt() else 100}%"
            }
    }

    /** " | skipped giant #12 spans 2 pictures": giant weak boxes drawn with no cover (rule 2). */
    private fun skippedText(entry: CaptureEntry): String {
        val skipped =
            entry.clips.entries
                .filter { it.value.source == ClipSource.SKIPPED }
                .sortedBy { it.key }
        if (skipped.isEmpty()) return ""
        return " | skipped giant " + skipped.joinToString(", ") { (id, c) -> "#$id spans ${c.parts} pictures" }
    }

    /** " | trimmed #98 x12": covers drawn with the trailing edge trimmed while the content moved, and in how many frames. */
    private fun trimmedText(entry: CaptureEntry): String {
        val trimmed =
            entry.clips.entries
                .filter { it.value.trims > 0 }
                .sortedBy { it.key }
        if (trimmed.isEmpty()) return ""
        return " | trimmed " + trimmed.joinToString(", ") { (id, c) -> "#$id x${c.trims}" }
    }

    /** "AD", or "none -> COVER_FIRST" when this check changed it (item 15a: the line showed only the after). */
    private fun shroudText(entry: CaptureEntry): String {
        val after = entry.shroud?.name ?: "none"
        if (entry.shroudAtCapture == entry.shroud) return after
        return "${entry.shroudAtCapture?.name ?: "none"} -> $after"
    }

    private fun answerText(a: AnswerLog): String {
        val face =
            when {
                !a.facePath -> "no face path"
                a.face == null -> "no face"
                a.faceGender == null -> "face too small or unsure (${round(a.face.score)})"
                else -> "face ${result(a.faceGender)}"
            }
        val body = if (a.bodySkipped) "skipped" else a.body?.let(::result) ?: result(a.result)
        return "${result(a.result)} ${a.source.label} (body $body, $face)"
    }

    private fun person(
        t: TrackLog,
        clip: ClipNote?,
    ): JsonObject =
        buildJsonObject {
            put("id", t.id)
            put("box", box(t.box))
            // 2026-12-21: hidden people only. The cover's area with its margin, before and after its limit.
            clip?.let {
                putJsonObject("clip") {
                    put("by", it.source.label)
                    put("areaBefore", it.before.roundToInt())
                    put("areaAfter", it.after.roundToInt())
                    put("parts", it.parts)
                    if (it.source == ClipSource.SKIPPED) put("reason", "spans ${it.parts} pictures")
                    put("trims", it.trims)
                }
            }
            put("held", t.held)
            put("confirmed", t.confirmed)
            put("framesSeen", t.framesSeen)
            putJsonObject("lastAnswer") {
                put("gender", t.gender.name)
                put("confidence", round(t.confidence))
                put("source", t.source.label)
            }
            put("votes", t.votes)
            put("decision", t.rule.decision.name)
            put("rule", t.rule.name)
            // Decision 0053: shown on agreeing heads, so each new capture checks the person again.
            put("provisional", t.rule == HideRule.AGREEING_HEADS)
            val a = t.answer
            if (a == null) {
                put("classifiedNow", false)
            } else {
                put("classifiedNow", true)
                putJsonObject("answer") {
                    put("gender", a.result.gender.name)
                    put("confidence", round(a.result.confidence))
                    put("source", a.source.label)
                    put("ms", millis(a.nanos))
                    put("facePath", a.facePath)
                    a.body?.let { put("body", genderJson(it)) }
                    put("bodySkipped", a.bodySkipped)
                    putJsonObject("face") {
                        put("found", a.face != null)
                        put("usable", a.faceGender != null)
                        a.face?.let {
                            put("box", box(it.box))
                            put("score", round(it.score))
                        }
                        a.faceGender?.let { put("answer", genderJson(it)) }
                    }
                    // Decision 0062: only when a usable face got an answer from the age head.
                    a.baby?.let {
                        putJsonObject("baby") {
                            put("isBaby", it)
                            a.babyScore?.let { s ->
                                put("babyLogOdds", round(s.baby))
                                put("childLogOdds", round(s.child))
                            }
                        }
                    }
                }
            }
        }

    private fun genderJson(r: GenderResult): JsonObject =
        buildJsonObject {
            put("gender", r.gender.name)
            put("confidence", round(r.confidence))
        }

    private fun result(r: GenderResult): String = "${r.gender.name.first()} ${String.format(Locale.ROOT, "%.2f", r.confidence)}"

    private fun box(b: BoundingBox): JsonArray =
        buildJsonArray {
            add(JsonPrimitive(b.left.roundToInt()))
            add(JsonPrimitive(b.top.roundToInt()))
            add(JsonPrimitive(b.right.roundToInt()))
            add(JsonPrimitive(b.bottom.roundToInt()))
        }

    private fun round(value: Float): Double = (value * 1000f).roundToInt() / 1000.0

    private fun millis(nanos: Long): Double = (nanos / 10_000L) / 100.0
}

/** A small copy of one frame for debug reports, nearest-neighbor scaled. Screen boxes map with [x] and [y]. */
internal class DebugThumbnail(
    val width: Int,
    val height: Int,
    /** ARGB, row by row; may be longer than `width * height`. */
    val pixels: IntArray,
    private val screenLeft: Float,
    private val screenTop: Float,
    /** Screen pixels per thumbnail pixel. */
    private val screenPerPixel: Float,
) {
    fun x(screenX: Float): Float = (screenX - screenLeft) / screenPerPixel

    fun y(screenY: Float): Float = (screenY - screenTop) / screenPerPixel

    companion object {
        /** The long side of a thumbnail, in pixels. */
        const val MAX_SIDE = 512

        /** The size [of] gives a frame of [width] by [height]. */
        fun sizeFor(
            width: Int,
            height: Int,
            maxSide: Int = MAX_SIDE,
        ): Pair<Int, Int> {
            val scale = minOf(1f, maxSide.toFloat() / maxOf(width, height))
            return maxOf(1, (width * scale).roundToInt()) to maxOf(1, (height * scale).roundToInt())
        }

        /** Scales [frame] into [buffer] (grown when too small). */
        fun of(
            frame: PixelFrame,
            buffer: IntArray,
            maxSide: Int = MAX_SIDE,
        ): DebugThumbnail {
            val (w, h) = sizeFor(frame.width, frame.height, maxSide)
            val out = if (buffer.size >= w * h) buffer else IntArray(w * h)
            val sx = frame.width.toFloat() / w
            val sy = frame.height.toFloat() / h
            for (y in 0 until h) {
                val row = minOf(frame.height - 1, (y * sy).toInt()) * frame.width
                for (x in 0 until w) out[y * w + x] = frame.pixels[row + minOf(frame.width - 1, (x * sx).toInt())]
            }
            return DebugThumbnail(w, h, out, frame.screenLeft, frame.screenTop, frame.screenScale * sx)
        }
    }
}

package com.ghadd.core.detection.fake

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox

/** Test double. Returns queued frames first, then [detections]. */
class FakePersonDetector(
    var detections: List<Detection> = emptyList(),
) : PersonDetector {
    private val queued = ArrayDeque<List<Detection>>()

    var calls: Int = 0
        private set
    var closed: Boolean = false
        private set

    /** Each list answers one future [detect] call, in order. */
    fun enqueue(vararg frames: List<Detection>) {
        queued.addAll(frames)
    }

    override fun detect(frame: PixelFrame): List<Detection> {
        check(!closed) { "detector is closed" }
        calls++
        return queued.removeFirstOrNull() ?: detections
    }

    override fun close() {
        closed = true
    }
}

/** Test double. Answers with [answer] for each box. */
class FakeGenderClassifier(
    var answer: (BoundingBox) -> GenderResult = { GenderResult.UNKNOWN },
) : GenderClassifier {
    val classified = ArrayList<BoundingBox>()

    var closed: Boolean = false
        private set

    override fun classify(
        frame: PixelFrame,
        box: BoundingBox,
    ): GenderResult {
        check(!closed) { "classifier is closed" }
        classified.add(box)
        return answer(box)
    }

    override fun close() {
        closed = true
    }
}

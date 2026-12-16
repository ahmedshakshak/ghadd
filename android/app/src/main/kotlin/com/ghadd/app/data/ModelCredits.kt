package com.ghadd.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What a credited model does. The About screen words each role in en and ar. */
enum class ModelRole { PERSON_DETECTOR, FACE_DETECTOR, GENDER_ENCODER, FACE_ENCODER }

/** One bundled model to credit. [name] is the display name, from `NOTICE.txt` when it describes the file. */
data class ModelCredit(
    val role: ModelRole,
    val name: String,
    val license: String,
    val source: String,
)

/** Builds the About model credits from the bundled `models.json` and `NOTICE.txt`, so they follow the shipped models. */
object ModelCredits {
    private val json = Json { ignoreUnknownKeys = true }
    private val noticeLine = Regex("""^(\S+\.tflite):\s*(.+?)(?:,\s*exported to LiteRT)?\.?\s*$""")
    private val encoderSuffix = Regex("""\s+image encoder$""")

    /**
     * Detector, face detector and encoder entries, in that order. The face head shares the body
     * encoder file in the shipped build, so the encoder is credited once. Unreadable JSON gives none.
     */
    fun parse(
        modelsJson: String?,
        notice: String?,
    ): List<ModelCredit> {
        val root =
            try {
                modelsJson?.let { json.parseToJsonElement(it).jsonObject }
            } catch (_: Exception) {
                null
            } ?: return emptyList()
        val described = describedFiles(notice)

        fun credit(
            key: String,
            role: ModelRole,
        ): ModelCredit? {
            val o = (root[key] as? JsonObject) ?: return null
            val file = o.text("file") ?: return null
            val name = described[file] ?: o.text("name") ?: file
            return ModelCredit(role, name, o.text("license").orEmpty(), o.text("source").orEmpty())
        }
        val body = (root["genderClassifier"] as? JsonObject)?.text("file")
        val faceFile = (root["faceGender"] as? JsonObject)?.text("file")
        return listOfNotNull(
            credit("detector", ModelRole.PERSON_DETECTOR),
            credit("faceDetector", ModelRole.FACE_DETECTOR),
            credit("genderClassifier", ModelRole.GENDER_ENCODER),
            if (faceFile != null && faceFile != body) credit("faceGender", ModelRole.FACE_ENCODER) else null,
        )
    }

    /** File name to its description in `NOTICE.txt`, such as `gender.tflite: TinyCLIP ViT-39M/16 image encoder, exported to LiteRT.` */
    private fun describedFiles(notice: String?): Map<String, String> =
        notice
            ?.lineSequence()
            .orEmpty()
            .mapNotNull { line -> noticeLine.matchEntire(line.trim())?.destructured }
            .associate { (file, text) -> file to text.replace(encoderSuffix, "") }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}

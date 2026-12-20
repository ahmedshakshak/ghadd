package com.ghadd.core.model

/** Why the shield keeps the default gender model, not the one for the graphics chip (decision 0057). */
enum class GpuGenderSkip(
    /** The words logs and reports use. */
    val label: String,
) {
    /** `models.json` names no such file, or the file is absent or fails its sha256. */
    NO_FILE("no file"),

    /** The default model is at or under [LightMode.SLOW_GENDER_MODEL_MILLIS]. Nothing was loaded. */
    FAST_PHONE("fast phone"),

    /** The graphics chip did not compile or run the file. */
    COMPILE_FAILED("compile failed"),

    /** It ran, but not faster than the default model. */
    NOT_FASTER("not faster"),

    /** The last attempt for this file and app version never ended: it killed the process. */
    CRASH_GUARD("crash guard"),
}

/**
 * Which gender model the shield runs, and what its last attempt on the graphics chip did
 * (decision 0057). For logs, debug reports and Diagnostics. Times and names only, no personal data.
 */
data class GenderModelStatus(
    /** True when the model for the graphics chip is in use. False: the default model. */
    val gpu: Boolean = false,
    /** True while the attempt runs in the background. The shield uses the default model meanwhile. */
    val preparing: Boolean = false,
    /** Why the default model stays. Null while [gpu] or [preparing]. */
    val skip: GpuGenderSkip? = null,
    /** The file problem, or the error text of the model runtime, at most [MAX_DETAIL] characters. */
    val detail: String? = null,
    /** How long the graphics chip took to compile the file. */
    val compileMillis: Long? = null,
    /** True when files of an earlier compile were there to load. */
    val cacheHit: Boolean? = null,
    /** True when compile files are on disk after the attempt. */
    val cacheSaved: Boolean? = null,
    /** One run of the file on the graphics chip. */
    val runMillis: Long? = null,
    /** One run of the default model, as measured when the models opened (decision 0055). */
    val defaultMillis: Long? = null,
    /** The graphics backend asked for, such as "automatic". Null when nothing was compiled. */
    val backend: String? = null,
) {
    /** "gpu" or "default". */
    val inUse: String get() = if (gpu) GPU else DEFAULT

    companion object {
        const val GPU = "gpu"
        const val DEFAULT = "default"

        /** Error texts are cut to this length before they reach a log or a report. */
        const val MAX_DETAIL = 300

        /** [text] on one line, cut to [MAX_DETAIL] characters. */
        fun trimDetail(text: String?): String? =
            text
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(MAX_DETAIL)
                ?.takeIf { it.isNotEmpty() }
    }
}

/** Decision 0057: when the shield tries the gender model for the graphics chip, and when it keeps it. Pure. */
object GpuGenderChoice {
    /**
     * True when the default model is slow enough to try: one run takes more than
     * [LightMode.SLOW_GENDER_MODEL_MILLIS]. Not measured counts as fast.
     */
    fun shouldTry(defaultMillis: Long?): Boolean = defaultMillis != null && defaultMillis > LightMode.SLOW_GENDER_MODEL_MILLIS

    /**
     * Null: switch to the graphics chip. Else why not. [compiled] is false when the chip did not
     * compile or run the file; [gpuMillis] is one run on the chip. The file must be faster than the
     * default model, not just as fast.
     */
    fun verdict(
        defaultMillis: Long?,
        compiled: Boolean,
        gpuMillis: Long?,
    ): GpuGenderSkip? =
        when {
            defaultMillis == null || !shouldTry(defaultMillis) -> GpuGenderSkip.FAST_PHONE
            !compiled || gpuMillis == null -> GpuGenderSkip.COMPILE_FAILED
            gpuMillis >= defaultMillis -> GpuGenderSkip.NOT_FASTER
            else -> null
        }
}

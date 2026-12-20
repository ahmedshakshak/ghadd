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

    /** The file is not on the phone yet. It downloads on Wi-Fi ([GpuDownloadChoice]). */
    WAITING_FOR_DOWNLOAD("waiting for download"),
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

/** Decision 0057, amended: where the download of the graphics chip model stands. */
enum class GpuDownloadPhase(
    /** The words logs and reports use. */
    val label: String,
) {
    /** A fast phone, no `gpu` section, or a tripped crash guard. [GpuDownloadStatus.reason] says which. */
    NOT_NEEDED("not needed"),

    /** The phone is slow and the file is missing. The download waits for an unmetered network. */
    WAITING_FOR_WIFI("waiting for wifi"),

    DOWNLOADING("downloading"),

    /** The file is on the phone and matches `models.json`. */
    DOWNLOADED("downloaded"),

    /** The last try failed. [GpuDownloadStatus.reason] says why. A later try may still work. */
    FAILED("failed"),
}

/** The download of the graphics chip model, for reports and Diagnostics. Sizes and short reasons only. */
data class GpuDownloadStatus(
    val phase: GpuDownloadPhase,
    /** Bytes on the phone so far, while [phase] is [GpuDownloadPhase.DOWNLOADING]. */
    val bytes: Long? = null,
    /** The file size `models.json` gives. */
    val size: Long? = null,
    /** Why it is not needed, or why it failed, at most [GenderModelStatus.MAX_DETAIL] characters. */
    val reason: String? = null,
)

/**
 * Decision 0057, amended: when the app downloads the graphics chip model. Pure. Fast phones never
 * download. Mobile data never downloads, also not as a fallback.
 */
object GpuDownloadChoice {
    enum class Decision(
        /** The words logs and reports use. */
        val label: String,
    ) {
        /** Not measured yet: no shield has opened the models. */
        NOT_MEASURED("not measured"),
        FAST_PHONE("fast phone"),

        /** The bundled `models.json` has no usable `gpu` section. */
        NO_GPU_SECTION("no gpu section"),

        /** The file is on the phone and checked. */
        ALREADY_THERE("already there"),

        /** The last attempt for this file and app version killed the process. */
        CRASH_GUARD("crash guard"),
        WAIT_FOR_WIFI("waiting for wifi"),
        DOWNLOAD("download"),
    }

    /**
     * [defaultMillis]: the default gender model's last measured run. [gpuSection]: the bundled
     * `models.json` names the file with a sha256 and a size. [fileReady]: the file is there and
     * matches. [guardTripped]: the crash guard holds this file and app version. [unmetered]: the
     * phone is on Wi-Fi or another unmetered network.
     */
    fun decide(
        defaultMillis: Long?,
        gpuSection: Boolean,
        fileReady: Boolean,
        guardTripped: Boolean,
        unmetered: Boolean,
    ): Decision =
        when {
            defaultMillis == null -> Decision.NOT_MEASURED
            !GpuGenderChoice.shouldTry(defaultMillis) -> Decision.FAST_PHONE
            !gpuSection -> Decision.NO_GPU_SECTION
            fileReady -> Decision.ALREADY_THERE
            guardTripped -> Decision.CRASH_GUARD
            !unmetered -> Decision.WAIT_FOR_WIFI
            else -> Decision.DOWNLOAD
        }

    /** The status a [decision] shows before any byte moves. */
    fun status(
        decision: Decision,
        size: Long?,
    ): GpuDownloadStatus =
        when (decision) {
            Decision.ALREADY_THERE -> GpuDownloadStatus(GpuDownloadPhase.DOWNLOADED, size = size)
            Decision.WAIT_FOR_WIFI -> GpuDownloadStatus(GpuDownloadPhase.WAITING_FOR_WIFI, size = size)
            Decision.DOWNLOAD -> GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = 0L, size = size)
            else -> GpuDownloadStatus(GpuDownloadPhase.NOT_NEEDED, size = size, reason = decision.label)
        }
}

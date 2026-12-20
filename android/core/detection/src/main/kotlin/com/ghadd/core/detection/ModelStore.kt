package com.ghadd.core.detection

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Reads model files by name. Returns null when a file is absent. */
fun interface ModelSource {
    fun open(name: String): InputStream?

    /** True when [name] is there. Reads nothing. */
    fun has(name: String): Boolean = open(name)?.use { true } ?: false
}

/** Files in the app's assets, under [directory]. */
class AssetModelSource(
    private val assets: AssetManager,
    private val directory: String = ModelStore.ASSET_DIRECTORY,
) : ModelSource {
    override fun open(name: String): InputStream? =
        try {
            assets.open("$directory/$name")
        } catch (e: FileNotFoundException) {
            null
        }
}

/** The result of looking for models. */
sealed interface ModelAvailability {
    /**
     * [faceDetectorFile] and [faceGenderFile] are set only when [spec] has a face path whose files
     * check out (decision 0043). Otherwise the face path is off and `spec.faceProblem` says why.
     */
    data class Ready(
        val spec: ModelSpec,
        val detectorFile: File,
        val classifierFile: File,
        val origin: Origin,
        val faceDetectorFile: File? = null,
        val faceGenderFile: File? = null,
    ) : ModelAvailability

    /** No usable models. [reason] is for logs, not for users. */
    data class Missing(
        val reason: String,
    ) : ModelAvailability

    enum class Origin {
        /** Downloaded after install (future over-the-air updates, decision 0015). */
        DOWNLOADED,

        /** Shipped in the app's assets. */
        BUNDLED,
    }
}

/**
 * The result of looking for the gender model for the graphics chip (decision 0057). A missing or bad
 * file never makes the models [ModelAvailability.Missing]: the shield keeps the default pair.
 */
sealed interface GpuModelAvailability {
    data class Ready(
        val gpu: ModelSpec.Gpu,
        val file: File,
    ) : GpuModelAvailability

    /** [reason] is for logs and reports, not for users. */
    data class Missing(
        val reason: String,
    ) : GpuModelAvailability
}

/**
 * Finds the detector and classifier, and the optional face models (decision 0043). Looks in
 * [downloadedDir] first, then in the bundled assets.
 * Every file must match the sha256 in its `models.json`. Bundled files are copied once into
 * [bundledCacheDir], because the runtime loads models from files.
 *
 * [load] does not look at the model for the graphics chip. [findGpuModel] does, on request
 * (decision 0057). That file is downloaded on slow phones into [downloadedDir] and used there. A
 * download in progress lives in [partialDir], where nothing looks for models.
 *
 * Never throws for missing or bad models; it returns [ModelAvailability.Missing]. Does disk I/O:
 * call it off the main thread.
 */
class ModelStore(
    private val downloadedDir: File,
    private val bundled: ModelSource,
    private val bundledCacheDir: File,
    private val partialDir: File = File(downloadedDir.parentFile, "${downloadedDir.name}-partial"),
) {
    fun load(): ModelAvailability {
        val downloaded = loadDownloaded()
        if (downloaded is ModelAvailability.Ready) return downloaded
        val fromAssets = loadBundled()
        if (fromAssets is ModelAvailability.Ready) return fromAssets
        val first = (downloaded as ModelAvailability.Missing).reason
        val second = (fromAssets as ModelAvailability.Missing).reason
        return ModelAvailability.Missing("downloaded: $first; bundled: $second")
    }

    /**
     * Decision 0057: the file `spec.gpu` names. Looks in [downloadedDir] first, then in the bundled
     * assets, and checks its sha256. The hash fixes the content, so the file may come from either
     * place, whatever the origin of [spec]. Reads the whole file: call it off the shield's threads.
     *
     * A downloaded file is used where it lies. A downloaded file with the wrong hash is deleted, so
     * the next download replaces it. A bundled copy is removed once a downloaded file serves.
     */
    fun findGpuModel(spec: ModelSpec): GpuModelAvailability {
        val gpu = spec.gpu ?: return GpuModelAvailability.Missing(spec.gpuProblem ?: NO_GPU_SECTION)
        return try {
            val downloaded = checkDownloaded(gpu.file, gpu.sha256)
            if (downloaded == null) {
                File(bundledCacheDir, gpu.file).delete()
                return GpuModelAvailability.Ready(gpu, gpuFile(gpu))
            }
            if (gpuFile(gpu).isFile) gpuFile(gpu).delete()
            if (!bundledCacheDir.isDirectory && !bundledCacheDir.mkdirs()) {
                return GpuModelAvailability.Missing("downloaded: $downloaded; bundled: cannot create $bundledCacheDir")
            }
            val cached = File(bundledCacheDir, gpu.file)
            val bundled = cacheBundled(gpu.file, gpu.sha256) ?: return GpuModelAvailability.Ready(gpu, cached)
            // A copy from an older models release has the wrong hash now.
            cached.delete()
            GpuModelAvailability.Missing("downloaded: $downloaded; bundled: $bundled")
        } catch (e: IOException) {
            GpuModelAvailability.Missing("cannot read ${gpu.file}: ${e.message}")
        }
    }

    /** The bundled `models.json`, the source of truth for the download (decision 0057). Null when it is absent or bad. */
    fun bundledSpec(): ModelSpec? =
        try {
            bundled.open(ModelSpec.FILE_NAME)?.use { ModelSpec.parse(it.readBytes().decodeToString()) }
        } catch (e: ModelSpecException) {
            null
        } catch (e: IOException) {
            null
        }

    /** Where the downloaded file for the graphics chip lives, and where [findGpuModel] looks first. */
    fun gpuFile(gpu: ModelSpec.Gpu): File = File(downloadedDir, gpu.file)

    /** Where a download of that file grows. Named by its sha256, so a part of an older file is never resumed. */
    fun gpuPartialFile(gpu: ModelSpec.Gpu): File = File(partialDir, "${gpu.sha256.lowercase()}.part")

    /** True when the app's assets carry the file: local test builds only. */
    fun bundlesGpuModel(gpu: ModelSpec.Gpu): Boolean = bundled.has(gpu.file)

    /** Cheap: true when the file is downloaded or bundled. Reads no byte. [findGpuModel] still checks it. */
    fun hasGpuModel(gpu: ModelSpec.Gpu): Boolean = gpuFile(gpu).isFile || bundlesGpuModel(gpu)

    /**
     * Checks the downloaded file against the size and sha256 in [gpu]. Returns the problem, or null
     * when it matches. A file that does not match is deleted. Reads the whole file.
     */
    fun checkDownloadedGpu(gpu: ModelSpec.Gpu): String? {
        val file = gpuFile(gpu)
        if (!file.isFile) return "${gpu.file} is absent"
        val size = gpu.size
        val problem =
            when {
                size != null && file.length() != size -> "${gpu.file}: size ${file.length()}, expected $size"
                !Sha256.of(file).equals(gpu.sha256, ignoreCase = true) -> "${gpu.file}: sha256 mismatch"
                else -> return null
            }
        file.delete()
        return problem
    }

    /**
     * Removes what an older models release left: parts of other files, an old file of another size
     * and files [gpu] does not name. With no [gpu], every downloaded file for the graphics chip goes.
     * A downloaded models set keeps the files its own `models.json` names.
     */
    fun cleanUpGpu(gpu: ModelSpec.Gpu?) {
        val part = gpu?.let { gpuPartialFile(it).name }
        partialDir.listFiles()?.filter { it.name != part }?.forEach { it.deleteRecursively() }
        val keep = HashSet<String>()
        gpu?.let { keep += it.file }
        val manifest = File(downloadedDir, ModelSpec.FILE_NAME)
        if (manifest.exists()) {
            val set =
                try {
                    ModelSpec.parse(manifest.readText())
                } catch (e: ModelSpecException) {
                    return
                } catch (e: IOException) {
                    return
                }
            keep += ModelSpec.FILE_NAME
            keep += (set.files + set.faceFiles).map { it.first } + listOfNotNull(set.gpu?.file)
        }
        downloadedDir.listFiles()?.filter { it.isFile && it.name !in keep }?.forEach { it.delete() }
        val size = gpu?.size ?: return
        gpuFile(gpu).takeIf { it.isFile && it.length() != size }?.delete()
    }

    private fun loadDownloaded(): ModelAvailability {
        val manifest = File(downloadedDir, ModelSpec.FILE_NAME)
        if (!manifest.isFile) return ModelAvailability.Missing("no ${ModelSpec.FILE_NAME}")
        val spec =
            try {
                ModelSpec.parse(manifest.readText())
            } catch (e: ModelSpecException) {
                return ModelAvailability.Missing(e.message ?: "bad ${ModelSpec.FILE_NAME}")
            } catch (e: IOException) {
                return ModelAvailability.Missing("cannot read ${ModelSpec.FILE_NAME}: ${e.message}")
            }
        for ((name, sha256) in spec.files) {
            val problem = checkDownloaded(name, sha256)
            if (problem != null) return ModelAvailability.Missing(problem)
        }
        // Face models are optional: a bad one only turns the face path off.
        val faceProblem = spec.faceFiles.firstNotNullOfOrNull { (name, sha256) -> checkDownloaded(name, sha256) }
        return ready(if (faceProblem == null) spec else spec.withoutFaces(faceProblem), downloadedDir, ModelAvailability.Origin.DOWNLOADED)
    }

    private fun checkDownloaded(
        name: String,
        sha256: String,
    ): String? {
        val file = File(downloadedDir, name)
        if (!file.isFile) return "$name is absent"
        if (!Sha256.of(file).equals(sha256, ignoreCase = true)) return "$name: sha256 mismatch"
        return null
    }

    private fun loadBundled(): ModelAvailability {
        val spec =
            try {
                val text = bundled.open(ModelSpec.FILE_NAME)?.use { it.readBytes().decodeToString() }
                text?.let(ModelSpec::parse) ?: return ModelAvailability.Missing("no ${ModelSpec.FILE_NAME}")
            } catch (e: ModelSpecException) {
                return ModelAvailability.Missing(e.message ?: "bad ${ModelSpec.FILE_NAME}")
            } catch (e: IOException) {
                return ModelAvailability.Missing("cannot read ${ModelSpec.FILE_NAME}: ${e.message}")
            }
        if (!bundledCacheDir.isDirectory && !bundledCacheDir.mkdirs()) return ModelAvailability.Missing("cannot create $bundledCacheDir")
        for ((name, sha256) in spec.files) {
            val problem = cacheBundled(name, sha256)
            if (problem != null) return ModelAvailability.Missing(problem)
        }
        // Face models are optional: a bad one only turns the face path off.
        val faceProblem = spec.faceFiles.firstNotNullOfOrNull { (name, sha256) -> cacheBundled(name, sha256) }
        val kept = if (faceProblem == null) spec else spec.withoutFaces(faceProblem)
        // Files from an older app version are no longer needed. A copy for the graphics chip stays
        // only while the assets carry the file (decision 0057).
        val gpuCopy = kept.gpu?.file?.takeIf { bundled.has(it) }
        val wanted = (kept.files + kept.faceFiles).map { it.first }.toSet() + listOfNotNull(gpuCopy)
        bundledCacheDir.listFiles()?.filter { it.name !in wanted }?.forEach { it.delete() }
        return ready(kept, bundledCacheDir, ModelAvailability.Origin.BUNDLED)
    }

    /** Makes sure [name] is in the cache with the right hash. Returns a problem, or null. */
    private fun cacheBundled(
        name: String,
        sha256: String,
    ): String? {
        val cached = File(bundledCacheDir, name)
        if (cached.isFile && Sha256.of(cached).equals(sha256, ignoreCase = true)) return null
        return copyVerified(name, sha256, cached)
    }

    /** Copies [name] from the assets into [target]. Returns a problem, or null on success. */
    private fun copyVerified(
        name: String,
        sha256: String,
        target: File,
    ): String? {
        val part = File(target.parentFile, "${target.name}.part")
        try {
            val input = bundled.open(name) ?: return "$name is absent"
            val actual = input.use { source -> part.outputStream().use { Sha256.copy(source, it) } }
            if (!actual.equals(sha256, ignoreCase = true)) {
                part.delete()
                return "$name: sha256 mismatch"
            }
            target.delete()
            if (!part.renameTo(target)) return "cannot write $target"
            return null
        } catch (e: IOException) {
            part.delete()
            return "cannot copy $name: ${e.message}"
        }
    }

    private fun ready(
        spec: ModelSpec,
        dir: File,
        origin: ModelAvailability.Origin,
    ) = ModelAvailability.Ready(
        spec,
        File(dir, spec.detector.file),
        File(dir, spec.genderClassifier.file),
        origin,
        spec.faceDetector?.let { File(dir, it.file) },
        spec.faceGender?.let { File(dir, it.file) },
    )

    companion object {
        /** Asset folder of bundled models. The build fetches them there (decision 0029). */
        const val ASSET_DIRECTORY = "models"

        /** Why there is no model for the graphics chip when `models.json` names none (decision 0057). */
        const val NO_GPU_SECTION = "${ModelSpec.FILE_NAME} has no ${ModelSpec.GPU} section"

        /**
         * Downloaded models in `filesDir/models`, then bundled assets via `noBackupFilesDir/models-bundled`.
         * Downloads in progress in `filesDir/models-partial`.
         */
        fun create(context: Context): ModelStore =
            ModelStore(
                downloadedDir = File(context.filesDir, "models"),
                bundled = AssetModelSource(context.assets),
                bundledCacheDir = File(context.noBackupFilesDir, "models-bundled"),
                partialDir = File(context.filesDir, "models-partial"),
            )
    }
}

internal object Sha256 {
    fun of(file: File): String = file.inputStream().use { copy(it, null) }

    /** Copies [input] to [output] (if any) and returns the lowercase hex digest. */
    fun copy(
        input: InputStream,
        output: OutputStream?,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            output?.write(buffer, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

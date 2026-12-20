import groovy.json.JsonSlurper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.ghadd.core.detection"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 30
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:policy"))
    // LiteRT pulls Play AI-pack delivery (ai-delivery, asset-delivery, Play Core, play-services-*)
    // for its AiPackModelProvider. Those are proprietary, and Ghadd never uses that class: models
    // ship as plain assets. So both groups stay out of every build (decision 0040).
    implementation(libs.litert) { excludeGooglePlay() }
    implementation(libs.litert.gpu) { excludeGooglePlay() }
    implementation(libs.serialization.json)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
}

fun ModuleDependency.excludeGooglePlay() {
    exclude(group = "com.google.android.gms")
    exclude(group = "com.google.android.play")
}

/**
 * Downloads `models.json`, the model files it names and `NOTICE.txt` into generated assets
 * (`models/`), when they are absent (decision 0029).
 *
 * Debug builds use the rolling `models-latest` release and check each model file against
 * `models.json`. Offline, or with no release yet, they log a warning and the app reports "models
 * missing". Release builds use the dated tag in `models.lock.json` and check every file, including
 * `models.json` and `NOTICE.txt`, against the lock. There a failed download or a wrong hash fails
 * the build (decision 0040). Skip the fetch with `-Pghadd.fetchModels=false`. Take the files from
 * a local folder instead with `-Pghadd.modelsDir=<path>`, for example in an offline F-Droid build;
 * the same checks apply.
 *
 * The gender model for the graphics chip (decision 0057) is not bundled: slow phones download it
 * on Wi-Fi. A local debug build can bundle it with `-Pghadd.bundleGpuModel=true`, when `models.json`
 * has a `gpu` section. It is optional then: with no such file in the release, the build passes and
 * bundles the rest. Release builds never bundle it. When `models.lock.json` lists the file, its
 * sha256 must match `models.json`.
 */
abstract class FetchModelsTask : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val fetch: Property<Boolean>

    /** File name to sha256 from `models.lock.json`. Empty for debug builds. */
    @get:Input
    abstract val pinned: MapProperty<String, String>

    /** True bundles the gender model for the graphics chip. Local debug builds only. */
    @get:Input
    abstract val bundleGpu: Property<Boolean>

    /** A local folder with the files, used instead of [baseUrl]. */
    @get:Optional
    @get:InputDirectory
    abstract val localDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("models")
        dir.mkdirs()
        val canRead = fetch.get() || localDir.isPresent
        if (!canRead) {
            if (pinned.get().isEmpty()) {
                logger.info("ghadd: model fetch disabled; the build bundles only the files already in $dir")
            } else if (!complete(dir)) {
                // A release never bundles files the lock does not vouch for.
                dir.listFiles()?.forEach { it.delete() }
                logger.warn("ghadd: model fetch disabled; this release build has no models")
            }
        } else if (complete(dir)) {
            logger.info("ghadd: models present in $dir")
        } else {
            try {
                download(dir)
            } catch (e: Exception) {
                dir.listFiles()?.forEach { it.delete() }
                if (pinned.get().isNotEmpty()) {
                    throw GradleException("ghadd: pinned models not taken from ${source()}: ${e.message}", e)
                }
                logger.warn("ghadd: models not downloaded (${e.javaClass.simpleName}: ${e.message}). The app will report models missing.")
            }
        }
        syncGpuModel(dir, canRead)
    }

    private fun complete(dir: File): Boolean {
        // The lock's entry for the graphics chip is optional: syncGpuModel handles it.
        val lock = pinned.get() - GPU_MODEL
        if (lock.isNotEmpty()) {
            return lock.all { (name, sha) -> dir.resolve(name).let { it.isFile && sha256(it.readBytes()).equals(sha, ignoreCase = true) } }
        }
        val manifest = dir.resolve("models.json")
        if (!manifest.isFile || !dir.resolve(NOTICE).isFile) return false
        // A changed local folder is copied again.
        val local = localDir.orNull?.asFile?.resolve("models.json")
        if (local != null && !(local.isFile && local.readBytes().contentEquals(manifest.readBytes()))) return false
        return try {
            modelFiles(manifest.readText()).all { (name, _) -> dir.resolve(name).let { it.isFile && it.length() > 0 } }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Decision 0057: puts the gender model for the graphics chip next to the others, when asked and
     * `models.json` in [dir] names one. Optional: a file that cannot be taken is left out with a
     * warning, and the app downloads it on a slow phone. Without [bundleGpu] the file is removed.
     */
    private fun syncGpuModel(
        dir: File,
        canRead: Boolean,
    ) {
        val manifest = dir.resolve("models.json")
        if (!manifest.isFile) return
        val locked = pinned.get()[GPU_MODEL]
        val entry =
            try {
                gpuModelFile(manifest.readText())
            } catch (e: Exception) {
                logger.warn("ghadd: models.json has a bad gpu section (${e.message}); no model for the graphics chip is bundled")
                null
            }
        if (entry == null) {
            if (locked != null) throw GradleException("ghadd: models.lock.json lists $GPU_MODEL, but models.json names none")
            return
        }
        val (name, sha) = entry
        val target = dir.resolve(name)
        if (locked != null && !locked.equals(sha, ignoreCase = true)) {
            throw GradleException("ghadd: $name: models.json and models.lock.json disagree")
        }
        if (!bundleGpu.get()) {
            if (target.delete()) logger.lifecycle("ghadd: removed $name from the build; slow phones download it")
            return
        }
        try {
            if (target.isFile && sha256(target.readBytes()).equals(sha, ignoreCase = true)) return
            target.delete()
            check(canRead) { "model fetch disabled" }
            val bytes = readSource(name)
            val actual = sha256(bytes)
            check(actual.equals(sha, ignoreCase = true)) { "$name: sha256 $actual does not match models.json" }
            writeAtomically(target, bytes)
            logger.lifecycle("ghadd: copied $name (${bytes.size / 1_000_000} MB, for the graphics chip) from ${source()} into $dir")
        } catch (e: Exception) {
            target.delete()
            if (locked != null) throw GradleException("ghadd: pinned $name not taken from ${source()}: ${e.message}", e)
            logger.warn("ghadd: $name not bundled (${e.javaClass.simpleName}: ${e.message}). Slow phones download it.")
        }
    }

    private fun readSource(name: String): ByteArray {
        val local = localDir.orNull?.asFile
        if (local != null) return local.resolve(name).readBytes()
        val client =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        return get(client, "${baseUrl.get().trimEnd('/')}/$name")
    }

    private fun download(dir: File) {
        val client =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        val local = localDir.orNull?.asFile
        val base = baseUrl.get().trimEnd('/')
        val read = { name: String -> if (local != null) local.resolve(name).readBytes() else get(client, "$base/$name") }
        val lock = pinned.get() - GPU_MODEL
        val manifestBytes = read("models.json")
        checkPinned("models.json", manifestBytes)
        val files = modelFiles(manifestBytes.decodeToString())
        for ((name, sha256) in files) {
            check(lock.isEmpty() || lock[name].equals(sha256, ignoreCase = true)) { "$name: models.json and models.lock.json disagree" }
            val bytes = read(name)
            val actual = sha256(bytes)
            check(actual.equals(sha256, ignoreCase = true)) { "$name: sha256 $actual does not match models.json" }
            writeAtomically(dir.resolve(name), bytes)
        }
        val notice = read(NOTICE)
        checkPinned(NOTICE, notice)
        writeAtomically(dir.resolve(NOTICE), notice)
        // models.json last: its presence marks a complete download.
        writeAtomically(dir.resolve("models.json"), manifestBytes)
        logger.lifecycle("ghadd: copied ${files.size} model files and $NOTICE from ${source()} into $dir")
    }

    private fun source(): String = localDir.orNull?.asFile?.path ?: baseUrl.get()

    /** In release builds, every file must match `models.lock.json`. */
    private fun checkPinned(
        name: String,
        bytes: ByteArray,
    ) {
        val expected = pinned.get()[name] ?: return
        val actual = sha256(bytes)
        check(actual.equals(expected, ignoreCase = true)) { "$name: sha256 $actual does not match models.lock.json" }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun get(
        client: HttpClient,
        url: String,
    ): ByteArray {
        val request =
            HttpRequest
                .newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(2))
                .GET()
                .build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofByteArray())
        check(response.statusCode() == 200) { "GET $url returned ${response.statusCode()}" }
        return response.body()
    }

    /**
     * File name to sha256 for the detector and the classifier, and for the face models when
     * models.json has them (decision 0043). Names must be plain file names.
     */
    private fun modelFiles(json: String): List<Pair<String, String>> {
        val root = JsonSlurper().parseText(json) as Map<*, *>
        val keys = listOf("detector", "genderClassifier") + listOf("faceDetector", "faceGender").filter { root.containsKey(it) }
        val files =
            keys.map { key ->
                val entry = root[key] as? Map<*, *> ?: error("models.json has no $key")
                val name = entry["file"] as? String ?: error("$key.file missing")
                val sha = entry["sha256"] as? String ?: error("$key.sha256 missing")
                check(Regex("[A-Za-z0-9._-]+").matches(name) && name != "models.json" && name != NOTICE) { "bad file name: $name" }
                name to sha
            }
        // The body and face heads may share one encoder file (decision 0043): one download per file.
        val unique = files.distinct()
        check(unique.map { it.first }.toSet().size == unique.size) { "models.json gives one file two sha256 values" }
        return unique
    }

    /**
     * File name and sha256 of the gender model for the graphics chip, or null when models.json has
     * no `gpu` section (decision 0057). Its two entries must name one file.
     */
    private fun gpuModelFile(json: String): Pair<String, String>? {
        val root = JsonSlurper().parseText(json) as Map<*, *>
        val gpu = root["gpu"] ?: return null
        val entries =
            listOf("genderClassifier", "faceGender").map { key ->
                val entry = (gpu as? Map<*, *>)?.get(key) as? Map<*, *> ?: error("gpu.$key missing")
                val name = entry["file"] as? String ?: error("gpu.$key.file missing")
                val sha = entry["sha256"] as? String ?: error("gpu.$key.sha256 missing")
                name to sha
            }
        val (name, sha) = entries.first()
        check(entries.all { it == entries.first() }) { "gpu entries name different files" }
        check(Regex("[A-Za-z0-9._-]+").matches(name) && name != "models.json" && name != NOTICE) { "bad file name: $name" }
        check(Regex("[0-9a-fA-F]{64}").matches(sha)) { "gpu sha256 must be 64 hex digits" }
        check(modelFiles(json).none { it.first == name }) { "gpu uses another model's file" }
        return name to sha
    }

    private fun writeAtomically(
        target: File,
        bytes: ByteArray,
    ) {
        val tmp = File(target.parentFile, "${target.name}.part")
        tmp.writeBytes(bytes)
        check(tmp.renameTo(target) || (target.delete() && tmp.renameTo(target))) { "cannot write $target" }
    }

    private companion object {
        const val NOTICE = "NOTICE.txt"

        /** The name `models.lock.json` may list for the graphics chip model (decision 0057). */
        const val GPU_MODEL = "gender-gpu.tflite"
    }
}

/** Release builds bundle exactly this models release (decision 0040). */
val modelsLock: Pair<String, Map<String, String>> =
    run {
        val root = JsonSlurper().parse(file("models.lock.json")) as Map<*, *>
        val tag = root["tag"] as? String ?: error("models.lock.json: tag missing")
        check(Regex("models-[0-9]{8}(-[0-9a-f]{7})?").matches(tag)) { "models.lock.json: tag must be models-YYYYMMDD[-sha7], got $tag" }
        val entries = (root["files"] as? Map<*, *> ?: error("models.lock.json: files missing")).entries
        val files = entries.associate { (name, sha) -> name.toString() to sha.toString() }
        val required = setOf("models.json", "detector.tflite", "gender.tflite", "NOTICE.txt")
        // The face path (decision 0043) adds the face detector, and a face encoder unless it shares gender.tflite.
        // Decision 0057 adds the gender model for the graphics chip.
        val optional = setOf("face_detector.tflite", "face_gender.tflite", "gender-gpu.tflite")
        check(files.keys.containsAll(required) && (files.keys - required).all { it in optional }) {
            "models.lock.json: files must be $required, plus any of $optional"
        }
        check(files.values.all { Regex("[0-9a-f]{64}").matches(it) }) { "models.lock.json: every sha256 must be 64 lowercase hex digits" }
        tag to files
    }

val fetchModelsEnabled =
    providers
        .gradleProperty("ghadd.fetchModels")
        .map { it.toBoolean() }
        .orElse(!gradle.startParameter.isOffline)

val localModelsDir = providers.gradleProperty("ghadd.modelsDir").map { rootProject.layout.projectDirectory.dir(it) }

/** Decision 0057, amended: off by default. `-Pghadd.bundleGpuModel=true` bundles it in a local debug build. */
val bundleGpuModel = providers.gradleProperty("ghadd.bundleGpuModel").map { it.toBoolean() }.orElse(false)

// Slow phones download the graphics chip model on Wi-Fi. Release builds never bundle it.
android {
    buildFeatures { buildConfig = true }
    buildTypes {
        getByName("debug") { buildConfigField("boolean", "BUNDLES_GPU_MODEL", bundleGpuModel.get().toString()) }
        getByName("release") { buildConfigField("boolean", "BUNDLES_GPU_MODEL", "false") }
    }
}

val fetchModels =
    tasks.register<FetchModelsTask>("fetchModels") {
        description = "Debug builds: models from the rolling models-latest release."
        baseUrl.set(
            providers
                .gradleProperty("ghadd.modelsUrl")
                .orElse("https://github.com/ahmedshakshak/ghadd/releases/download/models-latest"),
        )
        fetch.set(fetchModelsEnabled)
        pinned.set(emptyMap())
        bundleGpu.set(bundleGpuModel)
        localDir.set(localModelsDir)
        // Files from a local folder stay apart from downloaded ones, so neither is taken for the other.
        outputDir.set(
            layout.buildDirectory.dir(if (localModelsDir.isPresent) "generated/ghadd/modelAssetsLocal" else "generated/ghadd/modelAssets"),
        )
        // Runs every build, but only downloads when files are absent.
        outputs.upToDateWhen { false }
    }

val fetchPinnedModels =
    tasks.register<FetchModelsTask>("fetchPinnedModels") {
        description = "Release builds: models from the tag in models.lock.json, checked against its sha256 values."
        baseUrl.set("https://github.com/ahmedshakshak/ghadd/releases/download/${modelsLock.first}")
        fetch.set(fetchModelsEnabled)
        pinned.set(modelsLock.second)
        // Release builds never bundle it (decision 0057, amended).
        bundleGpu.set(false)
        localDir.set(localModelsDir)
        outputDir.set(layout.buildDirectory.dir("generated/ghadd/modelAssetsPinned"))
        outputs.upToDateWhen { false }
    }

/**
 * Copies LiteRT's `LICENSE` and `THIRD_PARTY_NOTICE.txt` out of its AAR into generated assets
 * (`licenses/`). The APK carries LiteRT's native code, so it carries these notices too; the
 * app's licenses screen shows them (decision 0040).
 */
abstract class LiteRtNoticesTask : DefaultTask() {
    @get:InputFiles
    abstract val aar: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("licenses")
        dir.mkdirs()
        val copies = mapOf("LICENSE" to "litert-license.txt", "THIRD_PARTY_NOTICE.txt" to "litert-third-party-notices.txt")
        ZipFile(aar.singleFile).use { zip ->
            for ((entry, name) in copies) {
                val found = zip.getEntry(entry) ?: throw GradleException("LiteRT AAR has no $entry")
                dir.resolve(name).writeBytes(zip.getInputStream(found).use { it.readBytes() })
            }
        }
    }
}

val liteRtAar =
    configurations
        .detachedConfiguration(dependencies.create("com.google.ai.edge.litert:litert:${libs.versions.litert.get()}@aar"))
        .apply { isTransitive = false }

val liteRtNotices =
    tasks.register<LiteRtNoticesTask>("liteRtNotices") {
        aar.from(liteRtAar)
        outputDir.set(layout.buildDirectory.dir("generated/ghadd/liteRtNotices"))
    }

androidComponents {
    onVariants { variant ->
        val task = if (variant.buildType == "release") fetchPinnedModels else fetchModels
        variant.sources.assets?.addGeneratedSourceDirectory(task, FetchModelsTask::outputDir)
        variant.sources.assets?.addGeneratedSourceDirectory(liteRtNotices, LiteRtNoticesTask::outputDir)
    }
}

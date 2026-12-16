import groovy.json.JsonSlurper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration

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
 * Downloads `models.json` and the model files from the rolling `models-latest` release into
 * generated assets (`models/`), when they are absent. Never fails the build: offline, or with no
 * release yet, it logs a warning and the app reports "models missing" (decision 0029).
 * Skip it with `-Pghadd.fetchModels=false`.
 */
abstract class FetchModelsTask : DefaultTask() {
    @get:Input
    abstract val baseUrl: Property<String>

    @get:Input
    abstract val fetch: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("models")
        dir.mkdirs()
        if (!fetch.get()) {
            logger.info("ghadd: model fetch disabled")
            return
        }
        if (complete(dir)) {
            logger.info("ghadd: models present in $dir")
            return
        }
        try {
            download(dir)
        } catch (e: Exception) {
            dir.listFiles()?.forEach { it.delete() }
            logger.warn("ghadd: models not downloaded (${e.javaClass.simpleName}: ${e.message}). The app will report models missing.")
        }
    }

    private fun complete(dir: File): Boolean {
        val manifest = dir.resolve("models.json")
        if (!manifest.isFile) return false
        return try {
            modelFiles(manifest.readText()).all { (name, _) -> dir.resolve(name).let { it.isFile && it.length() > 0 } }
        } catch (e: Exception) {
            false
        }
    }

    private fun download(dir: File) {
        val client =
            HttpClient
                .newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        val base = baseUrl.get().trimEnd('/')
        val manifestBytes = get(client, "$base/models.json")
        val files = modelFiles(manifestBytes.decodeToString())
        for ((name, sha256) in files) {
            val bytes = get(client, "$base/$name")
            val actual = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            check(actual.equals(sha256, ignoreCase = true)) { "$name: sha256 $actual does not match models.json" }
            writeAtomically(dir.resolve(name), bytes)
        }
        // models.json last: its presence marks a complete download.
        writeAtomically(dir.resolve("models.json"), manifestBytes)
        logger.lifecycle("ghadd: downloaded ${files.size} model files into $dir")
    }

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

    /** File name to sha256 for the detector and the classifier. Names must be plain file names. */
    private fun modelFiles(json: String): List<Pair<String, String>> {
        val root = JsonSlurper().parseText(json) as Map<*, *>
        return listOf("detector", "genderClassifier").map { key ->
            val entry = root[key] as? Map<*, *> ?: error("models.json has no $key")
            val name = entry["file"] as? String ?: error("$key.file missing")
            val sha = entry["sha256"] as? String ?: error("$key.sha256 missing")
            check(Regex("[A-Za-z0-9._-]+").matches(name) && name != "models.json") { "bad file name: $name" }
            name to sha
        }
    }

    private fun writeAtomically(
        target: File,
        bytes: ByteArray,
    ) {
        val tmp = File(target.parentFile, "${target.name}.part")
        tmp.writeBytes(bytes)
        check(tmp.renameTo(target) || (target.delete() && tmp.renameTo(target))) { "cannot write $target" }
    }
}

val fetchModels =
    tasks.register<FetchModelsTask>("fetchModels") {
        baseUrl.set(
            providers
                .gradleProperty("ghadd.modelsUrl")
                .orElse("https://github.com/ahmedshakshak/ghadd/releases/download/models-latest"),
        )
        fetch.set(
            providers
                .gradleProperty("ghadd.fetchModels")
                .map { it.toBoolean() }
                .orElse(!gradle.startParameter.isOffline),
        )
        outputDir.set(layout.buildDirectory.dir("generated/ghadd/modelAssets"))
        // Runs every build, but only downloads when files are absent.
        outputs.upToDateWhen { false }
    }

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(fetchModels, FetchModelsTask::outputDir)
    }
}

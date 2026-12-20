import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.process.ExecOperations
import java.io.ByteArrayOutputStream
import java.time.Instant
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Decision 0030: the `apk` flavor's release ships one APK per ABI plus a universal APK. AGP sets
// splits for the whole module, so they are on only when an apk release build is requested.
// Debug builds and the Play bundle (AAB) keep their single output.
val abiSplits =
    gradle.startParameter.taskNames.any {
        it.contains("ApkRelease", ignoreCase = true) || it.substringAfterLast(':') == "assembleRelease"
    }

// Decision 0057, amended: slow phones download the graphics chip model from the models release the
// build pins. Release builds: the tag in models.lock.json. Debug builds: models-latest, or the
// folder -Pghadd.gpuModelUrl=<url> names, to test with a local server. Release builds ignore it.
val modelsLockTag: String =
    (groovy.json.JsonSlurper().parse(rootProject.file("core/detection/models.lock.json")) as Map<*, *>)["tag"] as String
val releaseModelsUrl = "https://github.com/ahmedshakshak/ghadd/releases/download/$modelsLockTag/"
val debugModelsUrl: String =
    (
        providers.gradleProperty("ghadd.gpuModelUrl").orNull
            ?: providers.gradleProperty("ghadd.modelsUrl").orNull
            ?: "https://github.com/ahmedshakshak/ghadd/releases/download/models-latest"
    ).trimEnd('/') + "/"

// Decision 0011: the Play fallback switch. -Pghadd.adCoverAllowed=false builds without ad covering, to test it.
val adCoverAllowedOverride: Boolean? = providers.gradleProperty("ghadd.adCoverAllowed").orNull?.toBooleanStrict()

android {
    namespace = "com.ghadd.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.ghadd.app"
        minSdk = 30
        targetSdk = 36
        versionCode = 3
        versionName = "1.0.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Decision 0007: Play never ships ad-network lists; APK does.
    // Decision 0011: both cover full-screen ads. Set AD_COVER_ALLOWED false in `play` only if Google rejects it.
    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION", "\"play\"")
            buildConfigField("boolean", "AD_LISTS_ALLOWED", "false")
            buildConfigField("boolean", "AD_COVER_ALLOWED", (adCoverAllowedOverride ?: true).toString())
        }
        create("apk") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION", "\"apk\"")
            buildConfigField("boolean", "AD_LISTS_ALLOWED", "true")
            buildConfigField("boolean", "AD_COVER_ALLOWED", (adCoverAllowedOverride ?: true).toString())
        }
    }

    splits {
        abi {
            isEnable = abiSplits
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    // Decision 0037: release signing comes only from environment variables (the release workflow
    // sets them). Without them the release build stays unsigned and nothing secret is in the repo.
    val releaseKeystore = System.getenv("GHADD_KEYSTORE_FILE")
    val releaseSigning =
        if (!releaseKeystore.isNullOrBlank() && file(releaseKeystore).isFile) {
            signingConfigs.create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("GHADD_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("GHADD_KEY_ALIAS")
                keyPassword = System.getenv("GHADD_KEY_PASSWORD")
            }
        } else {
            null
        }

    // Decision 0046: test builds keep debug reports on by default. Debug builds always are; a release
    // build is one with -Pghadd.testBuild=true (test APKs for phones).
    val testRelease = providers.gradleProperty("ghadd.testBuild").orNull == "true"
    buildTypes {
        debug {
            buildConfigField("boolean", "TEST_BUILD", "true")
            buildConfigField("String", "MODELS_URL", "\"$debugModelsUrl\"")
        }
        release {
            buildConfigField("boolean", "TEST_BUILD", testRelease.toString())
            buildConfigField("String", "MODELS_URL", "\"$releaseModelsUrl\"")
            signingConfig = releaseSigning
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:data"))
    implementation(project(":core:blocklist"))
    implementation(project(":feature:vpn"))
    implementation(project(":feature:shield"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.activity.compose)
    // Per-app language on Android 11 and 12 (decision 0045). Apache-2.0.
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.work.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

/**
 * License of each dependency group in the app. A new group fails the build until its license is
 * checked for AGPL compatibility and added here (AGENTS.md, section 7; decision 0040).
 */
val licenseByGroup =
    mapOf(
        "androidx" to "Apache-2.0",
        "com.google.ai.edge.litert" to "Apache-2.0",
        "com.google.errorprone" to "Apache-2.0",
        "com.google.guava" to "Apache-2.0",
        "com.google.j2objc" to "Apache-2.0",
        "com.squareup.okhttp3" to "Apache-2.0",
        "com.squareup.okio" to "Apache-2.0",
        "org.jetbrains" to "Apache-2.0",
        "org.jspecify" to "Apache-2.0",
    )

/** Every external module in the resolved graph, as `group:name:version`. */
fun externalModules(root: ResolvedComponentResult): List<String> {
    val seen = LinkedHashSet<ResolvedComponentResult>()
    val queue = ArrayDeque(listOf(root))
    while (queue.isNotEmpty()) {
        val next = queue.removeFirst()
        if (seen.add(next)) next.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue.add(it.selected) }
    }
    return seen
        .mapNotNull { (it.id as? ModuleComponentIdentifier)?.let { id -> "${id.group}:${id.module}:${id.version}" } }
        .distinct()
        .sorted()
}

/** Writes `licenses/libraries.tsv` (module, tab, license) for the licenses screen (decision 0040). */
abstract class LibraryLicensesTask : DefaultTask() {
    @get:Input
    abstract val modules: ListProperty<String>

    @get:Input
    abstract val licenses: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun run() {
        val table = licenses.get()
        val unknown = mutableListOf<String>()
        val lines =
            modules.get().map { module ->
                val group = module.substringBefore(':')
                val license =
                    table.entries
                        .filter { (prefix, _) -> group == prefix || group.startsWith("$prefix.") }
                        .maxByOrNull { it.key.length }
                        ?.value
                if (license == null) unknown += module
                "$module\t$license"
            }
        if (unknown.isNotEmpty()) {
            throw GradleException(
                "No license known for ${unknown.joinToString()}. Check it is AGPL-compatible, then add its group to licenseByGroup in app/build.gradle.kts.",
            )
        }
        val dir = outputDir.get().asFile.resolve("licenses")
        dir.mkdirs()
        dir.resolve("libraries.tsv").writeText(lines.joinToString("\n", postfix = "\n"))
    }
}

/**
 * Copies the curated per-app lists, `blocklists/curated/apps/<name>.txt`, into assets as
 * `builtin-lists/app-<name>.txt`, plus `generated-at.txt`: when git last changed that folder.
 * The app blocks with them at once, offline; a list download from a newer set replaces them
 * (decision 0044). Without git the date is 1970, so any download wins.
 */
abstract class BuiltInListsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:Internal
    abstract val repoDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @TaskAction
    fun run() {
        val dir = outputDir.get().asFile.resolve("builtin-lists")
        dir.deleteRecursively()
        dir.mkdirs()
        val lists =
            sourceDir
                .get()
                .asFile
                .listFiles { f -> f.name.endsWith(".txt") }
                .orEmpty()
        if (lists.isEmpty()) throw GradleException("No curated app lists in ${sourceDir.get().asFile}")
        lists.sortedBy { it.name }.forEach { it.copyTo(dir.resolve("app-${it.name}")) }
        dir.resolve("generated-at.txt").writeText(lastChange() + "\n")
    }

    private fun lastChange(): String {
        val out = ByteArrayOutputStream()
        val seconds =
            try {
                exec.exec {
                    commandLine("git", "log", "-1", "--format=%ct", "--", sourceDir.get().asFile.absolutePath)
                    workingDir = repoDir.get().asFile
                    standardOutput = out
                    isIgnoreExitValue = true
                }
                out.toString().trim().toLongOrNull()
            } catch (e: Exception) {
                logger.warn("Built-in lists: no git date (${e.message}); downloads will replace them.")
                null
            }
        return Instant.ofEpochSecond(seconds ?: 0L).toString()
    }
}

androidComponents {
    onVariants { variant ->
        val builtInLists =
            tasks.register<BuiltInListsTask>("${variant.name}BuiltInLists") {
                sourceDir.set(rootProject.layout.projectDirectory.dir("../blocklists/curated/apps"))
                repoDir.set(rootProject.layout.projectDirectory.dir(".."))
                outputDir.set(layout.buildDirectory.dir("generated/ghadd/builtinLists/${variant.name}"))
            }
        variant.sources.assets?.addGeneratedSourceDirectory(builtInLists, BuiltInListsTask::outputDir)
        val task =
            tasks.register<LibraryLicensesTask>("${variant.name}LibraryLicenses") {
                modules.set(
                    variant.runtimeConfiguration.incoming.resolutionResult.rootComponent
                        .map(::externalModules),
                )
                licenses.set(licenseByGroup)
                outputDir.set(layout.buildDirectory.dir("generated/ghadd/licenses/${variant.name}"))
            }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LibraryLicensesTask::outputDir)
    }
}

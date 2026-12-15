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

android {
    namespace = "com.ghadd.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.ghadd.app"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-prototype"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Decision 0007: Play never ships ad-network lists; APK does.
    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION", "\"play\"")
            buildConfigField("boolean", "AD_LISTS_ALLOWED", "false")
        }
        create("apk") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION", "\"apk\"")
            buildConfigField("boolean", "AD_LISTS_ALLOWED", "true")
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

    buildTypes {
        release {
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

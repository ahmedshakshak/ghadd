plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.ghadd.feature.shield"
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
    // Public API: ShieldHost exposes SettingsRepository; AdHintSource exposes DnsEvent.
    api(project(":core:data"))
    api(project(":core:dns"))
    implementation(project(":core:policy"))
    implementation(project(":core:detection"))
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.serialization.json)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
}

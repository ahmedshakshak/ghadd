plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.ghadd.feature.vpn"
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
    api(project(":core:dns"))
    api(project(":core:data"))
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
    implementation(libs.androidx.core.ktx)
    testImplementation(testFixtures(project(":core:blocklist")))
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.coroutines.test)
}

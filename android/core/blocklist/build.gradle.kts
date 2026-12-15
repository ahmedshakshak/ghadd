plugins {
    alias(libs.plugins.kotlin.jvm)

}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:model"))
    testImplementation(libs.junit5.api)
    testImplementation(libs.junit5.params)
    testRuntimeOnly(libs.junit5.engine)
    testRuntimeOnly(libs.junit5.platform.launcher)
}

tasks.test { useJUnitPlatform() }

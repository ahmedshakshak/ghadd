plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    `java-test-fixtures`
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:model"))
    implementation(libs.serialization.json)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.params)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    val docs = rootProject.file("../docs/architecture")
    inputs.dir(docs).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("contractFiles")
    systemProperty("blocklist.testVectors", docs.resolve("blocklist-test-vectors.json").path)
    systemProperty("blocklist.goldenGhbl", docs.resolve("blocklist-golden.ghbl").path)
    systemProperty("blocklist.goldenTxt", docs.resolve("blocklist-golden.txt").path)
}

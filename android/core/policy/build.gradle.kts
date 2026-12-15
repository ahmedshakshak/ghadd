plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

dependencies {
    api(project(":core:model"))
    implementation(libs.serialization.json)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.junit.jupiter.api)
    testImplementation(libs.junit.jupiter.params)
    testRuntimeOnly(libs.junit.jupiter.engine)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
    // The real over-the-air rules file; tests parse it so a bad edit fails the build.
    val adRules = rootProject.file("feature/shield/src/main/assets/ad_rules.json")
    inputs.file(adRules)
    systemProperty("ghadd.adRulesPath", adRules.absolutePath)
}

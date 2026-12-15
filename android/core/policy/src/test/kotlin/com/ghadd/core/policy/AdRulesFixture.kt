package com.ghadd.core.policy

import java.io.File

/** Loads the real `feature/shield` asset. Gradle sets the path (see `core/policy/build.gradle.kts`). */
object AdRulesFixture {
    private val parsed: AdRules by lazy {
        val path = System.getProperty("ghadd.adRulesPath") ?: error("ghadd.adRulesPath is not set")
        AdRules.parse(File(path).readText(), appVersionCode = 1)
    }

    fun shipped(): AdRules = parsed
}

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ghadd"

// Pure Kotlin/JVM modules: business logic, unit-testable without Android.
include(":core:model")
include(":core:blocklist")
include(":core:dns")
include(":core:policy")

// Android library modules.
include(":core:detection")
include(":core:data")
include(":feature:vpn")
include(":feature:shield")

// The app.
include(":app")

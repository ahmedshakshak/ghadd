package com.ghadd.core.model

/** Build that runs the app (decision 0007). [id] matches `allowedIn` in lists.yaml. */
enum class Distribution(
    val id: String,
) {
    PLAY("play"),
    APK("apk"),
    IOS("ios"),
    ;

    companion object {
        fun fromId(id: String): Distribution =
            entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Unknown distribution: $id")
    }
}

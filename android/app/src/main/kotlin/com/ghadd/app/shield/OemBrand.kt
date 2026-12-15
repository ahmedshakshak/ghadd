package com.ghadd.app.shield

/**
 * Phone makers known to stop background apps (decision 0036, research lesson 4).
 * [slug] is the page on dontkillmyapp.com; empty means its home page.
 */
enum class OemBrand(
    val slug: String,
) {
    XIAOMI("xiaomi"),
    SAMSUNG("samsung"),
    HUAWEI("huawei"),
    OPPO("oppo"),
    VIVO("vivo"),
    ONEPLUS("oneplus"),
    OTHER(""),
    ;

    val helpUrl: String get() = if (slug.isEmpty()) HELP_HOME else "$HELP_HOME/$slug"

    companion object {
        const val HELP_HOME = "https://dontkillmyapp.com"

        /** From `Build.MANUFACTURER`, with `Build.BRAND` as a second hint. Sub-brands share their maker's steps. */
        fun from(
            manufacturer: String,
            brand: String = "",
        ): OemBrand {
            val names = "${manufacturer.lowercase()} ${brand.lowercase()}"
            return when {
                listOf("xiaomi", "redmi", "poco").any { it in names } -> XIAOMI
                "samsung" in names -> SAMSUNG
                listOf("huawei", "honor").any { it in names } -> HUAWEI
                "oneplus" in names -> ONEPLUS
                listOf("oppo", "realme").any { it in names } -> OPPO
                listOf("vivo", "iqoo").any { it in names } -> VIVO
                else -> OTHER
            }
        }
    }
}

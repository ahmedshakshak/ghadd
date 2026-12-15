package com.ghadd.core.policy

/**
 * Chooses between the `ad_rules.json` bundled in the APK and an over-the-air copy that the list
 * update downloaded (decisions 0021, 0034). Ad screens and labels change faster than app releases.
 *
 * A file counts only if it parses for this app ([AdRules.parse]). Of those, the higher `version`
 * wins; on a tie the downloaded copy wins. A broken or too-new download never replaces good rules.
 */
object AdRulesPicker {
    /** The rules to use and where they came from. */
    class Picked(
        val rules: AdRules,
        val downloaded: Boolean,
    )

    /**
     * [bundled] and [downloaded] are file texts, or null when absent. [onRejected] hears why a
     * present file was not usable, for logging. Returns null when neither file is usable.
     */
    fun pick(
        bundled: String?,
        downloaded: String?,
        appVersionCode: Int,
        onRejected: (downloaded: Boolean, error: AdRulesException) -> Unit = { _, _ -> },
    ): Picked? {
        val fromApk = bundled?.let { parseOrNull(it, appVersionCode) { e -> onRejected(false, e) } }
        val fromDownload = downloaded?.let { parseOrNull(it, appVersionCode) { e -> onRejected(true, e) } }
        return when {
            fromDownload != null && (fromApk == null || fromDownload.version >= fromApk.version) -> Picked(fromDownload, true)
            fromApk != null -> Picked(fromApk, false)
            else -> null
        }
    }

    private inline fun parseOrNull(
        json: String,
        appVersionCode: Int,
        onError: (AdRulesException) -> Unit,
    ): AdRules? =
        try {
            AdRules.parse(json, appVersionCode)
        } catch (e: AdRulesException) {
            onError(e)
            null
        }
}

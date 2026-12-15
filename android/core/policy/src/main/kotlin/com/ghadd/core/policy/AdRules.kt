package com.ghadd.core.policy

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.util.Locale

class AdRulesException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason {
        /** Not JSON, wrong types, missing or unknown keys. */
        MALFORMED,

        /** Well-formed but breaks a validation rule. */
        INVALID,

        /** `minAppVersion` is above this app's version code. */
        APP_TOO_OLD,
    }
}

/** A full-screen ad window that matched [AdRules.adScreen]. */
data class AdScreenMatch(
    val sdk: String,
    val rewarded: Boolean,
)

/**
 * Parsed and indexed `ad_rules.json` (decisions 0009, 0011, 0014).
 * All label matching uses [LabelText.normalize] and compares whole strings.
 */
class AdRules internal constructor(
    file: AdRulesFile,
) {
    val version: Int = file.version
    val minAppVersion: Int = file.minAppVersion

    private val adScreens = HashMap<String, AdScreenMatch>()
    private val sponsoredLabels = HashMap<String, Set<String>>()
    private val shortVideo = HashMap<String, ShortVideoSignals>()
    private val closeLabels: Set<String>
    private val closeViewIdWords: Set<String> = file.closeViewIdWords.toHashSet()

    private class ShortVideoSignals(
        val classNames: Set<String>,
        val viewIds: Set<String>,
        val contentDescriptions: Set<String>,
    )

    init {
        for (entry in file.adScreens) {
            entry.classNames.forEach { adScreens[it] = AdScreenMatch(entry.sdk, rewarded = false) }
            entry.rewardedClassNames.forEach { adScreens[it] = AdScreenMatch(entry.sdk, rewarded = true) }
        }
        for (entry in file.sponsored) {
            val labels =
                entry.labels.values
                    .flatten()
                    .mapTo(HashSet(), LabelText::normalize)
            entry.packages.forEach { sponsoredLabels[it] = labels }
        }
        for (entry in file.shortVideo) {
            val signals =
                ShortVideoSignals(
                    entry.classNames.toHashSet(),
                    entry.viewIds.toHashSet(),
                    entry.contentDescriptions.mapTo(HashSet(), LabelText::normalize),
                )
            entry.packages.forEach { shortVideo[it] = signals }
        }
        closeLabels = (file.closeLabels.values.flatten() + file.closeSymbols).mapTo(HashSet(), LabelText::normalize)
    }

    /** The ad SDK whose full-screen window class this is, or null. */
    fun adScreen(className: String): AdScreenMatch? = adScreens[className]

    fun hasSponsoredRules(packageName: String): Boolean = packageName in sponsoredLabels

    /** True if [text] is a Sponsored label of [packageName], in any language. */
    fun isSponsoredLabel(
        packageName: String,
        text: String,
    ): Boolean = sponsoredLabels[packageName]?.contains(LabelText.normalize(text)) == true

    fun hasShortVideoRules(packageName: String): Boolean = packageName in shortVideo

    fun isShortVideoWindow(
        packageName: String,
        className: String,
    ): Boolean = shortVideo[packageName]?.classNames?.contains(className) == true

    /** True if [node] alone marks a Reels or Shorts player of [packageName]. */
    fun isShortVideoNode(
        packageName: String,
        node: UiNode,
    ): Boolean {
        val signals = shortVideo[packageName] ?: return false
        node.viewIdResourceName?.let { if (it in signals.viewIds) return true }
        val description = node.contentDescription ?: return false
        return signals.contentDescriptions.isNotEmpty() &&
            LabelText.normalize(description) in signals.contentDescriptions
    }

    /** True if [text] is a close or skip label, in any language, or a close symbol. */
    fun isCloseLabel(text: String): Boolean = LabelText.normalize(text) in closeLabels

    /** True if a word of the view id's entry name is a close word: `iv_close`, `closeButton`, `skip_ad`. */
    fun isCloseViewId(viewIdResourceName: String): Boolean {
        val entry = viewIdResourceName.substringAfter(":id/")
        return idWords(entry).any { it in closeViewIdWords }
    }

    companion object {
        private val strict = Json
        private val lenient = Json { ignoreUnknownKeys = true }

        /**
         * Parses and validates [json]. [appVersionCode] is the app's `versionCode`.
         * Throws [AdRulesException]; callers keep their current rules on failure.
         */
        fun parse(
            json: String,
            appVersionCode: Int,
        ): AdRules {
            val header =
                decode(json) { lenient.decodeFromString(AdRulesHeader.serializer(), it) }
            if (appVersionCode < header.minAppVersion) {
                throw AdRulesException(
                    AdRulesException.Reason.APP_TOO_OLD,
                    "rules need app version ${header.minAppVersion}, this is $appVersionCode",
                )
            }
            val file = decode(json) { strict.decodeFromString(AdRulesFile.serializer(), it) }
            file.validate()
            return AdRules(file)
        }

        private inline fun <T> decode(
            json: String,
            block: (String) -> T,
        ): T =
            try {
                block(json)
            } catch (e: SerializationException) {
                throw AdRulesException(AdRulesException.Reason.MALFORMED, e.message ?: "malformed", e)
            }

        private val camelBoundary = Regex("([a-z0-9])([A-Z])")

        private fun idWords(entry: String): List<String> =
            entry
                .replace(camelBoundary, "$1_$2")
                .lowercase(Locale.ROOT)
                .split('_', '.')
                .filter { it.isNotEmpty() }
    }
}

package com.ghadd.core.policy

private val CLASS_NAME = Regex("[A-Za-z_$][\\w$]*(\\.[A-Za-z_$][\\w$]*)+")
private val PACKAGE_NAME = Regex("[A-Za-z][\\w]*(\\.[A-Za-z][\\w]*)+")
private val VIEW_ID = Regex("[A-Za-z][\\w.]*:id/[\\w.]+")
private val LANGUAGE = Regex("[a-z]{2,3}")
private val ID_WORD = Regex("[a-z]+")

/** Checks every rule in `ad-rules-format.md`, "Validation". Throws [AdRulesException] on the first problem. */
internal fun AdRulesFile.validate() {
    ensure(version >= 1, "version must be at least 1")
    ensure(minAppVersion >= 1, "minAppVersion must be at least 1")
    validateAdScreens()
    validateSponsored()
    validateShortVideo()
    ensure("en" in closeLabels, "closeLabels must have \"en\"")
    labelMap(closeLabels, "closeLabels")
    labels(closeSymbols, "closeSymbols", allowEmpty = true)
    strings(closeViewIdWords, "closeViewIdWords", ID_WORD)
}

private fun AdRulesFile.validateAdScreens() {
    ensure(adScreens.isNotEmpty(), "adScreens must not be empty")
    unique(adScreens.map { it.sdk }, "adScreens[].sdk")
    val allClasses = mutableListOf<String>()
    adScreens.forEachIndexed { i, entry ->
        val path = "adScreens[$i]"
        name(entry.sdk, "$path.sdk")
        ensure(entry.classNames.isNotEmpty(), "$path.classNames must not be empty")
        strings(entry.classNames, "$path.classNames", CLASS_NAME)
        strings(entry.rewardedClassNames, "$path.rewardedClassNames", CLASS_NAME, allowEmpty = true)
        allClasses += entry.classNames + entry.rewardedClassNames
    }
    unique(allClasses, "adScreens class names")
}

private fun AdRulesFile.validateSponsored() {
    ensure(sponsored.isNotEmpty(), "sponsored must not be empty")
    unique(sponsored.flatMap { it.packages }, "sponsored packages")
    sponsored.forEachIndexed { i, entry ->
        val path = "sponsored[$i]"
        name(entry.app, "$path.app")
        strings(entry.packages, "$path.packages", PACKAGE_NAME)
        labelMap(entry.labels, "$path.labels")
    }
}

private fun AdRulesFile.validateShortVideo() {
    ensure(shortVideo.isNotEmpty(), "shortVideo must not be empty")
    unique(shortVideo.flatMap { it.packages }, "shortVideo packages")
    shortVideo.forEachIndexed { i, entry ->
        val path = "shortVideo[$i]"
        name(entry.app, "$path.app")
        strings(entry.packages, "$path.packages", PACKAGE_NAME)
        strings(entry.classNames, "$path.classNames", CLASS_NAME, allowEmpty = true)
        strings(entry.viewIds, "$path.viewIds", VIEW_ID, allowEmpty = true)
        labels(entry.contentDescriptions, "$path.contentDescriptions", allowEmpty = true)
        val signals = entry.classNames.size + entry.viewIds.size + entry.contentDescriptions.size
        ensure(signals > 0, "$path needs at least one class name, view id or content description")
    }
}

private fun labelMap(
    map: Map<String, List<String>>,
    path: String,
) {
    ensure(map.isNotEmpty(), "$path must not be empty")
    for ((language, list) in map) {
        ensure(LANGUAGE.matches(language), "$path: bad language code \"$language\"")
        labels(list, "$path.$language")
    }
}

private fun labels(
    list: List<String>,
    path: String,
    allowEmpty: Boolean = false,
) {
    ensure(allowEmpty || list.isNotEmpty(), "$path must not be empty")
    list.forEach { trimmed(it, path) }
    val normalized = list.map(LabelText::normalize)
    ensure(normalized.none { it.isEmpty() }, "$path: a label is empty after normalization")
    unique(normalized, "$path (after normalization)")
}

private fun strings(
    list: List<String>,
    path: String,
    pattern: Regex,
    allowEmpty: Boolean = false,
) {
    ensure(allowEmpty || list.isNotEmpty(), "$path must not be empty")
    list.forEach { ensure(pattern.matches(it), "$path: bad value \"$it\"") }
    unique(list, path)
}

private fun name(
    value: String,
    path: String,
) {
    ensure(value.isNotBlank(), "$path must not be blank")
    trimmed(value, path)
}

private fun trimmed(
    value: String,
    path: String,
) = ensure(value == value.trim(), "$path: \"$value\" has leading or trailing spaces")

private fun unique(
    list: List<String>,
    path: String,
) {
    val seen = HashSet<String>()
    list.forEach { ensure(seen.add(it), "$path: duplicate \"$it\"") }
}

private fun ensure(
    condition: Boolean,
    message: String,
) {
    if (!condition) throw AdRulesException(AdRulesException.Reason.INVALID, message)
}

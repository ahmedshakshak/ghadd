package com.ghadd.core.policy

/**
 * Light mode (decision 0055): only the biggest people on screen may be checked. The rest are never
 * checked while they stay outside the biggest; [HidePolicy] covers or shows them by "Cover the rest".
 * Pure.
 */
object BiggestPeople {
    /**
     * People light mode checks: the biggest by on-screen box area. The Advanced screen text says
     * "the 2 biggest people" in English and Arabic; change it with this value.
     */
    const val LIGHT_MODE_PEOPLE = 2

    /**
     * Ids of the [count] tracks in [onScreen] with the biggest boxes. Ties go to the older track
     * (the lower id), so the choice is the same on every run. Ranked again on every capture.
     */
    fun ids(
        onScreen: List<Track>,
        count: Int = LIGHT_MODE_PEOPLE,
    ): Set<Int> {
        if (onScreen.size <= count) return onScreen.mapTo(HashSet(onScreen.size)) { it.id }
        return onScreen
            .sortedWith(compareByDescending<Track> { it.box.area }.thenBy { it.id })
            .take(count)
            .mapTo(HashSet(count)) { it.id }
    }
}

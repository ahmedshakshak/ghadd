package com.ghadd.core.blocklist

import com.ghadd.core.model.Distribution
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Parsed `manifest.json`. Use [listsFor] and [requireAllowed] so a build never loads a forbidden list. */
@Serializable
data class Manifest(
    val formatVersion: Int,
    val generatedAt: String,
    val lists: List<ManifestList>,
) {
    /** Only the lists whose `allowedIn` contains [distribution] (decision 0007). */
    fun listsFor(distribution: Distribution): List<ManifestList> = lists.filter { it.isAllowedIn(distribution) }

    /** Returns list [id]. Throws [GhblFormatException] if it is unknown or not allowed in [distribution]. */
    fun requireAllowed(
        id: String,
        distribution: Distribution,
    ): ManifestList {
        val list = lists.firstOrNull { it.id == id } ?: throw GhblFormatException("Unknown list: $id")
        if (!list.isAllowedIn(distribution)) {
            throw GhblFormatException("List $id is not allowed in ${distribution.id}")
        }
        return list
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Parses and validates [text]. Throws [GhblFormatException] on any contract break. */
        fun parse(text: String): Manifest {
            val manifest =
                try {
                    json.decodeFromString(serializer(), text)
                } catch (e: SerializationException) {
                    throw GhblFormatException("Invalid manifest: ${e.message}")
                }
            if (manifest.formatVersion != 1) {
                throw GhblFormatException("Unsupported manifest formatVersion ${manifest.formatVersion}")
            }
            for (list in manifest.lists) {
                for ((build, on) in list.defaultOn) {
                    if (on && build !in list.allowedIn) {
                        throw GhblFormatException("List ${list.id} is on by default in $build but not allowed there")
                    }
                }
            }
            return manifest
        }
    }
}

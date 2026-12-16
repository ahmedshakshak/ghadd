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
    /** Optional (decision 0034). Manifests written before it have none. */
    val extras: List<ManifestExtra> = emptyList(),
) {
    /** The extra with [id], or null when this manifest has none. */
    fun extra(id: String): ManifestExtra? = extras.firstOrNull { it.id == id }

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
            val files = HashSet<String>()
            for (list in manifest.lists) {
                requireFlatName(list.file, list.id)
                if (list.file in RESERVED_NAMES) throw GhblFormatException("List ${list.id} cannot be named ${list.file}")
                if (!files.add(list.file)) throw GhblFormatException("File ${list.file} is named twice")
                for ((build, on) in list.defaultOn) {
                    if (on && build !in list.allowedIn) {
                        throw GhblFormatException("List ${list.id} is on by default in $build but not allowed there")
                    }
                }
            }
            val ids = HashSet<String>()
            for (extra in manifest.extras) {
                requireFlatName(extra.file, extra.id)
                if (extra.file in RESERVED_NAMES && RESERVED_NAMES[extra.file] != extra.id) {
                    throw GhblFormatException("Extra ${extra.id} cannot be named ${extra.file}")
                }
                if (!ids.add(extra.id)) throw GhblFormatException("Extra ${extra.id} is listed twice")
                if (!files.add(extra.file)) throw GhblFormatException("File ${extra.file} is named twice")
            }
            return manifest
        }

        /** The manifest's own file name, in a zip and in a list set. */
        const val FILE_NAME = "manifest.json"

        /**
         * File names with a fixed meaning, each mapped to the only extra id that may use it, or
         * null for none. A list named `manifest.json` used to overwrite the manifest in the set
         * (review 2026-12-16). The compiler checks the same names.
         */
        private val RESERVED_NAMES =
            mapOf(
                FILE_NAME to null,
                "CURRENT" to null,
                "safesearch.json" to ManifestExtra.SAFE_SEARCH,
                "ad_rules.json" to ManifestExtra.AD_RULES,
            )

        /** Files are stored and downloaded by these names, so a path must never sneak in. */
        private fun requireFlatName(
            name: String,
            owner: String,
        ) {
            if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) {
                throw GhblFormatException("Unsafe file name for $owner: $name")
            }
        }
    }
}

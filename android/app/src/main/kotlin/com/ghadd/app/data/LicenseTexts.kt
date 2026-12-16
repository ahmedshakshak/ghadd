package com.ghadd.app.data

import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** License texts bundled in the APK (decision 0040). */
enum class LicenseDoc(
    val asset: String,
) {
    /** `NOTICE.txt` of the models release, next to the model files. */
    MODEL_NOTICE("models/NOTICE.txt"),
    APACHE_2("licenses/Apache-2.0.txt"),

    /** LiteRT's `LICENSE` and `THIRD_PARTY_NOTICE.txt`, copied from its AAR at build time. */
    LITERT_LICENSE("licenses/litert-license.txt"),
    LITERT_NOTICES("licenses/litert-third-party-notices.txt"),
}

/** One dependency group, such as `androidx.compose.ui`, with its modules and license. */
data class LibraryGroup(
    val group: String,
    val modules: List<String>,
    val license: String,
)

interface LicenseTexts {
    /** The text of [doc], or null when this build does not carry it. */
    suspend fun read(doc: LicenseDoc): String?

    /** True when this build carries [doc]. */
    suspend fun has(doc: LicenseDoc): Boolean

    /** The app's libraries, from the list the build generates. */
    suspend fun libraries(): List<LibraryGroup>

    /** The model credits, from the bundled `models.json` and `NOTICE.txt`. Empty when this build has no models. */
    suspend fun modelCredits(): List<ModelCredit> = emptyList()

    companion object {
        const val LIBRARIES_ASSET = "licenses/libraries.tsv"
        const val MODELS_ASSET = "models/models.json"

        /**
         * Parses `group:name:version<TAB>license` lines into groups, sorted by group. Several
         * licenses in one group make several entries.
         */
        fun parseLibraries(tsv: String): List<LibraryGroup> =
            tsv
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { line ->
                    val (module, license) = line.split('\t').takeIf { it.size == 2 } ?: return@mapNotNull null
                    val parts = module.split(':')
                    if (parts.size != 3) return@mapNotNull null
                    Triple(parts[0], "${parts[1]} ${parts[2]}", license)
                }.groupBy({ it.first to it.third }, { it.second })
                .map { (key, modules) -> LibraryGroup(key.first, modules.distinct().sorted(), key.second) }
                .sortedWith(compareBy({ it.group }, { it.license }))
    }
}

class AssetLicenseTexts(
    private val assets: AssetManager,
) : LicenseTexts {
    override suspend fun read(doc: LicenseDoc): String? = readAsset(doc.asset)

    override suspend fun has(doc: LicenseDoc): Boolean =
        withContext(Dispatchers.IO) {
            try {
                assets.open(doc.asset).close()
                true
            } catch (_: IOException) {
                false
            }
        }

    override suspend fun libraries(): List<LibraryGroup> {
        val tsv = readAsset(LicenseTexts.LIBRARIES_ASSET) ?: return emptyList()
        return LicenseTexts.parseLibraries(tsv)
    }

    override suspend fun modelCredits(): List<ModelCredit> =
        ModelCredits.parse(readAsset(LicenseTexts.MODELS_ASSET), readAsset(LicenseDoc.MODEL_NOTICE.asset))

    private suspend fun readAsset(path: String): String? =
        withContext(Dispatchers.IO) {
            try {
                assets.open(path).bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                null
            }
        }
}

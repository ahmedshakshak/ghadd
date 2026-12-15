package com.ghadd.feature.shield

import android.content.Context
import com.ghadd.core.policy.AdRules
import com.ghadd.core.policy.AdRulesException
import java.io.IOException

/**
 * One place `ad_rules.json` can come from (decisions 0021, 0036). The bundled asset is
 * [AssetAdRulesProvider]. An over-the-air download joins through [ShieldHost.adRulesProviders].
 */
fun interface AdRulesProvider {
    /** The file's text, or null when this source has none. Called once when the shield starts. */
    fun read(): String?
}

/** The `ad_rules.json` that ships in the app. */
class AssetAdRulesProvider(
    private val context: Context,
) : AdRulesProvider {
    override fun read(): String? =
        try {
            context.assets.open(ASSET).use { it.readBytes().decodeToString() }
        } catch (_: IOException) {
            null
        }

    companion object {
        const val ASSET = "ad_rules.json"
    }
}

/** Picks the rules the shield uses. */
internal object AdRulesLoader {
    /**
     * Parses every source and keeps the ones this app can read. The highest `version` wins, so a
     * stale download never beats a newer bundled file. Ties go to the earlier source.
     * Returns null when no source is usable: Smart Strict triggers are then off.
     */
    fun load(
        sources: List<AdRulesProvider>,
        appVersionCode: Int,
        warn: (String, Throwable?) -> Unit,
    ): AdRules? {
        var best: AdRules? = null
        sources.forEachIndexed { index, source ->
            val json =
                try {
                    source.read()
                } catch (e: IOException) {
                    warn("ad rules source $index cannot be read", e)
                    null
                } ?: return@forEachIndexed
            try {
                val rules = AdRules.parse(json, appVersionCode)
                if (best == null || rules.version > best!!.version) best = rules
            } catch (e: AdRulesException) {
                warn("ad rules source $index rejected (${e.reason})", e)
            }
        }
        if (best == null) warn("no usable ad_rules.json; Smart Strict triggers are off", null)
        return best
    }
}

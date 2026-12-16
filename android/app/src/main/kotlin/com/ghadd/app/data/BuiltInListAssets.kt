package com.ghadd.app.data

import android.content.res.AssetManager
import com.ghadd.core.data.BuiltInLists
import java.io.IOException
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * The per-app lists in the APK's assets (decision 0044). The build's `BuiltInListsTask` writes
 * them from `blocklists/curated/apps` as `builtin-lists/app-<name>.txt`, with `generated-at.txt`.
 */
object BuiltInListAssets {
    const val DIR = "builtin-lists"

    fun load(assets: AssetManager): BuiltInLists {
        val names =
            try {
                assets.list(DIR).orEmpty()
            } catch (_: IOException) {
                emptyArray()
            }
        val texts =
            names
                .filter { it.startsWith(PREFIX) && it.endsWith(SUFFIX) }
                .associate { name -> name.removeSuffix(SUFFIX) to { assets.open("$DIR/$name").bufferedReader().use { it.readText() } } }
        return BuiltInLists(generatedAt(assets), texts)
    }

    /** Without a readable date, any download wins. */
    private fun generatedAt(assets: AssetManager): Instant =
        try {
            Instant.parse(
                assets
                    .open("$DIR/generated-at.txt")
                    .bufferedReader()
                    .use { it.readText() }
                    .trim(),
            )
        } catch (_: IOException) {
            Instant.EPOCH
        } catch (_: DateTimeParseException) {
            Instant.EPOCH
        }

    private const val PREFIX = "app-"
    private const val SUFFIX = ".txt"
}

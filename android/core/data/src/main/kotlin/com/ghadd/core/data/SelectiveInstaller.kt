package com.ghadd.core.data

import com.ghadd.core.blocklist.GhblFormatException
import com.ghadd.core.blocklist.Manifest
import com.ghadd.core.blocklist.ManifestExtra
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Fills a staging directory from the release's per-file assets (decision 0034): first
 * `<build>-manifest.json`, then only the files the user's lists need, as `<build>-<file>`.
 * A file whose sha256 matches the active set's copy is copied from there, not downloaded.
 * Every file is checked like the zip path (decision 0023).
 */
internal class SelectiveInstaller(
    private val client: OkHttpClient,
    private val distribution: Distribution,
) {
    /**
     * Returns the manifest, or null when the release has no per-file assets yet (no manifest asset,
     * or a manifest without the safe-search extra). The caller then falls back to the zip.
     * Throws on any other problem; the caller discards [staging] then.
     */
    fun install(
        base: HttpUrl,
        staging: File,
        current: File?,
        settings: FilterSettings?,
    ): Manifest? {
        val manifestBytes = fetchManifest(asset(base, Manifest.FILE_NAME)) ?: return null
        val manifest = Manifest.parse(manifestBytes.decodeToString())
        if (manifest.extra(ManifestExtra.SAFE_SEARCH) == null) return null
        // Same rule as the zip: one list this build may not have fails the whole update (decision 0007).
        for (list in manifest.lists) manifest.requireAllowed(list.id, distribution)

        val needed = ListResolver.needed(manifest, distribution, settings)
        val files = LinkedHashMap<String, String>()
        for (list in needed) files[list.file] = list.sha256
        for (extra in manifest.extras) if (extra.id in KNOWN_EXTRAS) files[extra.file] = extra.sha256

        var budget = ListInstaller.MAX_UNPACKED_BYTES
        for ((name, sha256) in files) {
            val target = File(staging, name)
            if (current != null && copyIfSame(File(current, name), target, sha256)) continue
            budget -= download(asset(base, name), target, sha256, budget)
        }
        for (list in needed) FileChecks.requireGhbl(File(staging, list.file), list)
        File(staging, Manifest.FILE_NAME).writeBytes(manifestBytes)
        return manifest
    }

    private fun asset(
        base: HttpUrl,
        file: String,
    ): HttpUrl = base.newBuilder().addPathSegment(assetName(distribution, file)).build()

    private fun fetchManifest(url: HttpUrl): ByteArray? =
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.code == HTTP_NOT_FOUND) return null
            if (!response.isSuccessful) throw IOException("Manifest download failed: HTTP ${response.code}")
            val source = response.body.source()
            if (source.request(MAX_MANIFEST_BYTES + 1)) throw GhblFormatException("Manifest is too large")
            source.buffer.readByteArray()
        }

    /** Downloads [url] into [target] and returns its size. */
    private fun download(
        url: HttpUrl,
        target: File,
        sha256: String,
        maxBytes: Long,
    ): Long {
        var size = 0L
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download of ${target.name} failed: HTTP ${response.code}")
            val actual = FileChecks.copyHashed(response.body.byteStream(), target, maxBytes) { size += it }
            if (!actual.equals(sha256, ignoreCase = true)) throw GhblFormatException("sha256 mismatch for ${target.name}")
        }
        return size
    }

    /** Copies [source] when its content still has [sha256]. False when it is absent or changed. */
    private fun copyIfSame(
        source: File,
        target: File,
        sha256: String,
    ): Boolean {
        if (!source.isFile) return false
        val actual =
            try {
                source.inputStream().use { FileChecks.copyHashed(it, target, ListInstaller.MAX_UNPACKED_BYTES) }
            } catch (_: IOException) {
                null
            }
        if (actual.equals(sha256, ignoreCase = true)) return true
        target.delete()
        return false
    }

    companion object {
        /** Extras this app uses. Others are left on the server. */
        val KNOWN_EXTRAS = setOf(ManifestExtra.SAFE_SEARCH, ManifestExtra.AD_RULES)

        private const val HTTP_NOT_FOUND = 404
        private const val MAX_MANIFEST_BYTES = 1L * 1024 * 1024

        /** Release asset name of [file] for [distribution]. Matches the compiler's `release.AssetName`. */
        fun assetName(
            distribution: Distribution,
            file: String,
        ): String = "${distribution.id}-$file"
    }
}
